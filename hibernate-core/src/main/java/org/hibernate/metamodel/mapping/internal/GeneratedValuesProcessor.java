package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.EventType;
import org.hibernate.generator.OnExecutionGenerator;
import org.hibernate.generator.values.GeneratedValues;
import org.hibernate.generator.values.GeneratedValuesMutationDelegate;
import org.hibernate.loader.ast.internal.LoaderSelectBuilder;
import org.hibernate.loader.ast.internal.NoCallbackExecutionContext;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;

import java.util.ArrayList;
import java.util.List;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;
import static org.hibernate.generator.values.internal.GeneratedValuesHelper.copyGeneratedValue;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.sql.results.spi.ListResultsConsumer.UniqueSemantic.FILTER;


/**
 * Responsible for retrieving {@linkplain OnExecutionGenerator database-generated}
 * attribute values after an {@code insert} or {@code update} statement is executed.
 * <p>
 * The values might have been retrieved early by an instance of {@link GeneratedValuesMutationDelegate},
 * which case the {@link GeneratedValues generatedValues} parameter of {@link #processGeneratedValues}
 * will already contain the values we need and this processor handles only the
 * {@link #setEntityAttributes setting of entity attributes}.
 * <p>
 * Note that the primary key / id attribute is always handled by the delegate.
 *
 * @see OnExecutionGenerator
 *
 * @author Steve Ebersole
 * @author Marco Belladelli
 */
public class GeneratedValuesProcessor {
	@Nullable private final SelectStatement selectStatement;
	@Nullable private final JdbcSelect jdbcSelect;
	private final List<AttributeMapping> generatedValuesToSelect;
	@Nullable private final JdbcParametersList jdbcParameters;

	private final EntityPersister entityDescriptor;

	public GeneratedValuesProcessor(
			EntityPersister entityDescriptor,
			List<AttributeMapping> generatedAttributes,
			EventType timing,
			SessionFactoryImplementor sessionFactory) {
		this.entityDescriptor = entityDescriptor;

		generatedValuesToSelect = generatedAttributes;
		if ( generatedValuesToSelect.isEmpty() || !needsSubsequentSelect( timing, generatedAttributes ) ) {
			selectStatement = null;
			jdbcSelect = null;
			jdbcParameters = null;
		}
		else {
			final var builder = JdbcParametersList.newBuilder();
			selectStatement = LoaderSelectBuilder.createSelect(
					entityDescriptor,
					generatedValuesToSelect,
					entityDescriptor.getIdentifierMapping(),
					null,
					1,
					new LoadQueryInfluencers( sessionFactory ),
					new LockOptions( LockMode.READ ),
					builder::add,
					new SqlAliasBaseManager(),
					sessionFactory
			);
			jdbcSelect =
					sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
							.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, selectStatement ) )
							.translate( JdbcParameterBindings.NO_BINDINGS, QueryOptions.NONE );
			jdbcParameters = builder.build();
		}
	}

	private boolean needsSubsequentSelect(EventType timing, List<AttributeMapping> generatedAttributes) {
		if ( hasFormula( generatedAttributes ) ) {
			return true;
		}
		if ( timing == EventType.INSERT ) {
			return entityDescriptor.getInsertDelegate() == null
				|| !entityDescriptor.getInsertDelegate().supportsArbitraryValues()
				// Check if we need to select more properties than what is processed by the identity delegate.
				// This can happen for on-execution generated values on non-identifier tables
				|| generatedAttributes.size() > numberOfGeneratedNonIdentifierProperties( timing );
		}
		else {
			return entityDescriptor.getUpdateDelegate() == null;
		}
	}

	private static boolean hasFormula(List<AttributeMapping> generatedAttributes) {
		for ( AttributeMapping generatedAttribute : generatedAttributes ) {
			if ( generatedAttribute instanceof SelectableMapping selectableMapping
					&& selectableMapping.isFormula() ) {
				return true;
			}
		}
		return false;
	}

	private int numberOfGeneratedNonIdentifierProperties(EventType timing) {
		if ( timing == EventType.INSERT) {
			return entityDescriptor.getInsertGeneratedProperties().size()
					- ( entityDescriptor.isIdentifierAssignedByInsert() ? 1 : 0 );
		}
		else {
			return 0;
		}
	}

	/**
	 * Find attributes generated by an {@link OnExecutionGenerator}.
	 *
	 * @return a list of {@link AttributeMapping}s.
	 */
	public static List<AttributeMapping> getGeneratedAttributes(EntityMappingType entityDescriptor, EventType timing) {
		// todo (6.0): For now, we rely on the entity metamodel as composite attributes report
		//             no generation timing even if they have attributes that would need generation
		final var generators = entityDescriptor.getEntityPersister().getGenerators();
		final List<AttributeMapping> generatedValuesToSelect = new ArrayList<>();
		entityDescriptor.forEachAttributeMapping( mapping -> {
			final var generator = generators[ mapping.getStateArrayPosition() ];
			if ( generator != null
					&& generator.generatedOnExecution()
					&& generator.getEventTypes().contains(timing) ) {
				generatedValuesToSelect.add( mapping );
			}
		} );
		return generatedValuesToSelect;
	}

	/**
	 * Obtain the generated values, and populate the snapshot and the fields of the entity instance.
	 */
	public void processGeneratedValues(
			Object entity,
			Object id,
			Object[] state,
			@Nullable GeneratedValues generatedValues,
			SharedSessionContractImplementor session) {
		if ( hasActualGeneratedValuesToSelect( session, entity ) ) {
			if ( selectStatement != null ) {
				final var results = executeSelect( id, session );
				assert results.size() == 1;
				setEntityAttributes( entity, state, results.get( 0 ), session );
			}
			else if ( generatedValues != null ) {
				// can be null when an update action resulted in a no-op (e.g. only changes to unowned association)
				final var results = generatedValues.getGeneratedValues( generatedValuesToSelect );
				setEntityAttributes( entity, state, results.toArray( new Object[0] ), session );
			}
		}
	}

	private boolean hasActualGeneratedValuesToSelect(SharedSessionContractImplementor session, Object entity) {
		for ( var attributeMapping : generatedValuesToSelect ) {
			if ( castNonNull( attributeMapping.getGenerator() ).generatedOnExecution( entity, session ) ) {
				return true;
			}
		}
		return false;
	}

	private List<Object[]> executeSelect(Object id, SharedSessionContractImplementor session) {
		final var jdbcParamBindings = getJdbcParameterBindings( id, session );
		return session.getFactory().getJdbcServices().getJdbcSelectExecutor().list(
				jdbcSelect,
				jdbcParamBindings,
				new NoCallbackExecutionContext( session ),
				RowTransformerArrayImpl.instance(),
				null,
				FILTER,
				1
		);
	}

	private JdbcParameterBindings getJdbcParameterBindings(Object id, SharedSessionContractImplementor session) {
		final var jdbcParamBindings = new JdbcParameterBindingsImpl( castNonNull( jdbcParameters ).size() );
		final int offset = jdbcParamBindings.registerParametersForEachJdbcValue(
				id,
				entityDescriptor.getIdentifierMapping(),
				jdbcParameters,
				session
		);
		assert offset == jdbcParameters.size();
		return jdbcParamBindings;
	}

	private void setEntityAttributes(
			Object entity, Object[] state, Object[] selectionResults,
			SharedSessionContractImplementor session) {
		final var factory = session.getFactory();
		final var propertyTypes = entityDescriptor.getPropertyTypes();
		for ( int i = 0; i < generatedValuesToSelect.size(); i++ ) {
			final var attribute = generatedValuesToSelect.get( i );
			final int position = attribute.getStateArrayPosition();
			final var type = propertyTypes[position];
			final var accessor =
					castNonNull( attribute.getAttributeMetadata() ).getPropertyAccess().getPropertyValueAccessor();
			final Object generatedValue = selectionResults[i];
			// keep the entity's own instance of a mutable value (an embeddable),
			// without reading an attribute which is not yet fetched
			final Object value =
					type.isMutable() && state[position] != UNFETCHED_PROPERTY
							? copyGeneratedValue( type, generatedValue, accessor.get( entity ), entity, session )
							: generatedValue;
			accessor.set( entity, value );
			// the snapshot must not share a mutable value (an embeddable) with the entity
			state[position] = type.deepCopy( value, factory );
		}
	}

	@Nullable
	public SelectStatement getSelectStatement() {
		return selectStatement;
	}

	public List<AttributeMapping> getGeneratedValuesToSelect() {
		return generatedValuesToSelect;
	}

	@Nullable
	public JdbcParametersList getJdbcParameters() {
		return jdbcParameters;
	}

	public EntityMappingType getEntityDescriptor() {
		return entityDescriptor;
	}

	@Nullable
	public JdbcSelect getJdbcSelect() {
		return jdbcSelect;
	}
}
