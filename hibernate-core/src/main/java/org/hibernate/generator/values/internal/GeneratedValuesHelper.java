package org.hibernate.generator.values.internal;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.generated.spi.GeneratedValuesSupport;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.EventType;
import org.hibernate.generator.values.GeneratedValueBasicResultBuilder;
import org.hibernate.generator.values.GeneratedValues;
import org.hibernate.generator.values.GeneratedValuesMutationDelegate;
import org.hibernate.id.insert.GetGeneratedKeysDelegate;
import org.hibernate.id.insert.InsertReturningDelegate;
import org.hibernate.id.insert.UniqueKeySelectingDelegate;
import org.hibernate.internal.util.collections.ArrayHelper;
import org.hibernate.id.CompositeNestedGeneratedValueGenerator;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.results.internal.TableGroupImpl;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.results.internal.ResultsHelper;
import org.hibernate.sql.results.internal.RowProcessingStateStandardImpl;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;
import org.hibernate.sql.results.jdbc.internal.DirectResultSetAccess;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesResultSetImpl;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesSourceProcessingStateStandardImpl;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMappingProducer;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.sql.results.spi.RowReader;
import org.hibernate.type.Type;

import static java.util.Collections.unmodifiableList;
import static org.hibernate.internal.NaturalIdHelper.getNaturalIdPropertyNames;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.sql.spi.mutation.MutationType.INSERT;
import static org.hibernate.sql.spi.mutation.MutationType.UPDATE;
import static org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingOptions.NO_OPTIONS;
import static org.hibernate.type.ForeignKeyDirection.FROM_PARENT;
import static org.hibernate.sql.model.internal.MutationLogging.MUTATION_LOGGER;

/**
 * Factory and helper methods for {@link GeneratedValuesMutationDelegate} framework.
 *
 * @author Marco Belladelli
 */
@Internal
public class GeneratedValuesHelper {

	public static GeneratedValues buildGeneratedValues(EntityPersister entityPersister, EventType timing) {
		var mutationDelegate = entityPersister.getMutationDelegate( timing == EventType.INSERT ? INSERT : UPDATE );
		final var mappingProducer = (GeneratedValuesMappingProducer) mutationDelegate.getGeneratedValuesMappingProducer();
		final var resultBuilders = mappingProducer.getResultBuilders();
		final List<ModelPart> generatedProperties = new ArrayList<>( resultBuilders.size() );
		for ( var resultBuilder : resultBuilders ) {
			generatedProperties.add( resultBuilder.getModelPart() );
		}

		return new GeneratedValuesImpl( generatedProperties );
	}

	/**
	 * Reads the {@linkplain EntityPersister#getGeneratedProperties(EventType) generated values}
	 * for the specified {@link ResultSet}.
	 *
	 * @param resultSet The result set from which to extract the generated values
	 * @param statement The prepared statement the result set was generated from
	 * @param persister The entity type which we're reading the generated values for
	 * @param session The session
	 *
	 * @return The generated values
	 *
	 * @throws SQLException Can be thrown while accessing the result set
	 * @throws HibernateException Indicates a problem reading back a generated value
	 */
	public static GeneratedValues getGeneratedValues(
			ResultSet resultSet,
			PreparedStatement statement,
			EntityPersister persister,
			EventType timing,
			SharedSessionContractImplementor session) throws SQLException {
		return getGeneratedValues( resultSet, statement, persister, timing, session, null );
	}

	/// Reads generated values, allowing a mutation's result checker to report a more
	/// specific failure before the generic missing-generated-values diagnostic.
	public static GeneratedValues getGeneratedValues(
			ResultSet resultSet,
			PreparedStatement statement,
			EntityPersister persister,
			EventType timing,
			SharedSessionContractImplementor session,
			Runnable emptyResultHandler) throws SQLException {
		if ( resultSet == null ) {
			return null;
		}

		final var mappingProducer =
				(GeneratedValuesMappingProducer)
						persister.getMutationDelegate( timing == EventType.INSERT ? INSERT : UPDATE )
								.getGeneratedValuesMappingProducer();
		final var resultBuilders = mappingProducer.getResultBuilders();
		final List<ModelPart> generatedProperties = new ArrayList<>( resultBuilders.size() );
		for ( var resultBuilder : resultBuilders ) {
			generatedProperties.add( resultBuilder.getModelPart() );
		}

		final var generatedValues = new GeneratedValuesImpl( generatedProperties );
		final var results = readGeneratedValues( resultSet, statement, persister, mappingProducer, session, emptyResultHandler );

		if ( MUTATION_LOGGER.isDebugEnabled() ) {
			MUTATION_LOGGER.generatedValuesExtracted(
					infoString( persister ),
					ArrayHelper.toString( results )
			);
		}

		for ( int i = 0; i < results.length; i++ ) {
			generatedValues.addGeneratedValue( generatedProperties.get( i ), results[i] );
		}

		return generatedValues;
	}

	/**
	 * Utility method that reads the generated values from the specified {@link ResultSet}
	 * using the {@link JdbcValuesMappingProducer} provided in input.
	 *
	 * @param resultSet the result set containing the generated values
	 * @param statement The prepared statement the result set was generated from
	 * @param persister the current entity persister
	 * @param mappingProducer the mapping producer to use when reading generated values
	 * @param session the current session
	 *
	 * @return an object array containing the generated values, order is consistent with the generated model parts list
	 */
	private static Object[] readGeneratedValues(
			ResultSet resultSet,
			PreparedStatement statement,
			EntityPersister persister,
			JdbcValuesMappingProducer mappingProducer,
			SharedSessionContractImplementor session,
			Runnable emptyResultHandler) {
		final var factory = session.getFactory();
		final var executionContext = new BaseExecutionContext( session );
		final var directResultSetAccess =
				new DirectResultSetAccess( session, statement, resultSet );
		final var influencers = session.getLoadQueryInfluencers();
		final var jdbcValues = new JdbcValuesResultSetImpl(
				directResultSetAccess,
				null,
				null,
				QueryOptions.NONE,
				true,
				mappingProducer.resolve( directResultSetAccess, influencers, factory ),
				null,
				executionContext
		);
		final var valuesProcessingState =
				new JdbcValuesSourceProcessingStateStandardImpl( executionContext, NO_OPTIONS );
		final RowReader<Object[]> rowReader = ResultsHelper.createRowReader(
				factory,
				RowTransformerArrayImpl.instance(),
				Object[].class,
				jdbcValues
		);
		final var rowProcessingState =
				new RowProcessingStateStandardImpl( valuesProcessingState, executionContext, rowReader, jdbcValues );
		final List<Object[]> results =
				ListResultsConsumer.<Object[]>instance( ListResultsConsumer.UniqueSemantic.NONE )
						.consume( jdbcValues, session, NO_OPTIONS, valuesProcessingState, rowProcessingState, rowReader );
		if ( results.isEmpty() ) {
			if ( emptyResultHandler != null ) {
				emptyResultHandler.run();
			}
			throw new HibernateException( "The database returned no natively generated values : "
											+ persister.getNavigableRole().getFullPath() );
		}
		return results.get( 0 );
	}

	/**
	 * Utility method that instantiates a {@link JdbcValuesMappingProducer} so it can be cached by the
	 * {@link GeneratedValuesMutationDelegate delegates} when they are instantiated.
	 *
	 * @param persister the current entity persister
	 * @param timing the timing of the mutation operation
	 * @param supportsArbitraryValues if we should process arbitrary (non-identifier) generated values
	 * @param supportsRowId if we should process {@link org.hibernate.metamodel.mapping.EntityRowIdMapping rowid}s
	 * {@code false} if we should retrieve the index through the column expression
	 *
	 * @return the instantiated jdbc values mapping producer
	 */
	public static GeneratedValuesMappingProducer createMappingProducer(
			EntityPersister persister,
			EventType timing,
			boolean supportsArbitraryValues,
			boolean supportsRowId) {
		return generatedValuesMappingProducer( persister, supportsArbitraryValues,
				getActualGeneratedModelParts( persister, timing, supportsArbitraryValues, supportsRowId ) );
	}

	public static GeneratedValuesMappingProducer createMappingProducer(
			EntityPersister persister,
			boolean supportsArbitraryValues,
			List<? extends ModelPart> generatedProperties) {
		return generatedValuesMappingProducer( persister, supportsArbitraryValues, generatedProperties );
	}

	private static GeneratedValuesMappingProducer generatedValuesMappingProducer(
			EntityPersister persister,
			boolean supportsArbitraryValues,
			List<? extends ModelPart> generatedProperties) {
		final var parentNavigablePath = new NavigablePath( persister.getEntityName() );
		// This is just a mock table group needed to correctly resolve expressions
		final var tableGroup = new TableGroupImpl(
				parentNavigablePath,
				null,
				new NamedTableReference( "t", "t" ),
				persister
		);
		// Create the mapping producer and add all result builders to it
		final var mappingProducer = new GeneratedValuesMappingProducer();
		for ( int i = 0; i < generatedProperties.size(); i++ ) {
			final var modelPart = generatedProperties.get( i );
			final var basicModelPart = modelPart.asBasicValuedModelPart();
			if ( basicModelPart != null ) {
				mappingProducer.addResultBuilder( new GeneratedValueBasicResultBuilder(
						parentNavigablePath.append( basicModelPart.getSelectableName() ),
						basicModelPart,
						tableGroup,
						// For composite identifiers we may expand generated identifier parts even when
						// supportsArbitraryValues is false; in that case, rely on positional ordering
						// instead of column name resolution.
						supportsArbitraryValues || !basicModelPart.isEntityIdentifierMapping()
								? i
								: null
				) );
			}
			else {
				throw new UnsupportedOperationException( "Unsupported generated ModelPart: " + modelPart.getPartName() );
			}
		}
		return mappingProducer;
	}

	public static BasicValuedModelPart getActualGeneratedModelPart(BasicValuedModelPart modelPart) {
		// Use the root entity descriptor's identifier mapping to get the correct selection
		// expression since we always retrieve generated values for the root table only
		return modelPart.isEntityIdentifierMapping()
				? modelPart.findContainingEntityMapping()
						.getRootEntityDescriptor()
						.getIdentifierMapping()
						.asBasicValuedModelPart()
				: modelPart;
	}

	/**
	 * Returns a list of {@link ModelPart}s that represent the actual generated values
	 * based on timing and the support flags passed in input.
	 */
	public static List<? extends ModelPart> getActualGeneratedModelParts(
			EntityPersister persister,
			EventType timing,
			boolean supportsArbitraryValues,
			boolean supportsRowId) {
		if ( timing == EventType.INSERT ) {
			if ( !supportsArbitraryValues ) {
				final var identifierMapping = persister.getIdentifierMapping();
				if ( identifierMapping instanceof CompositeIdentifierMapping compositeIdentifier
						&& persister.getGenerator() instanceof CompositeNestedGeneratedValueGenerator compositeGenerator ) {
					final boolean[] generatedColumns =
							compositeGenerator.getGeneratedOnExecutionColumnInclusions();
					if ( generatedColumns != null ) {
						return generatedIdentifierModelParts( compositeIdentifier, generatedColumns );
					}
				}
				return List.of( identifierMapping );
			}
			final var generatedProperties = persister.getInsertGeneratedProperties();
			final var expandedProperties =
					expandCompositeIdentifierGeneratedParts( persister, generatedProperties );
			if ( persister.getRowIdMapping() != null && supportsRowId ) {
				final List<ModelPart> newList =
						new ArrayList<>( expandedProperties.size() + 1 );
				newList.addAll( expandedProperties );
				newList.add( persister.getRowIdMapping() );
				return unmodifiableList( newList );
			}
			else {
				return expandedProperties;
			}
		}
		else {
			return persister.getUpdateGeneratedProperties();
		}
	}

	/**
	 * Creates the {@link GeneratedValuesMutationDelegate delegate} used to retrieve
	 * {@linkplain org.hibernate.generator.OnExecutionGenerator database generated values} on
	 * mutation execution through native returning or arbitrary JDBC generated
	 * keys declared by {@link Dialect#getGeneratedValuesSupport()}.
	 * <p>
	 * If the current {@link Dialect} doesn't support any of the available delegates this method returns {@code null}.
	 */
	public static GeneratedValuesMutationDelegate getGeneratedValuesDelegate(
			EntityPersister persister,
			EventType timing) {
		final var factory = persister.getFactory();
		final var generatedProperties = persister.getGeneratedProperties( timing );
		final boolean hasFormula =
				generatedProperties.stream()
					.anyMatch( part -> part instanceof SelectableMapping selectable
										&& selectable.isFormula() );
		final boolean hasRowId =
				timing == EventType.INSERT
						&& persister.getRowIdMapping() != null;
		final var dialect = factory.getJdbcServices().getDialect();
		final var generatedValuesSupport = dialect.getGeneratedValuesSupport();
		if ( hasRowId
				&& generatedValuesSupport.supports( GeneratedValuesSupport.Capability.INSERT_RETURNING )
				&& generatedValuesSupport.supports( GeneratedValuesSupport.Capability.INSERT_RETURNING_ROW_ID )
				&& noCustomSql( persister, timing ) ) {
			// Special case for RowId on INSERT, since GetGeneratedKeysDelegate doesn't support it
			// make InsertReturningDelegate the preferred method if the dialect supports it
			return new InsertReturningDelegate( persister, timing );
		}
		else if ( generatedProperties.isEmpty() ) {
			return null;
		}
		else if ( !hasFormula
				&& generatedValuesSupport.supports( GeneratedValuesSupport.Capability.ARBITRARY_GENERATED_KEYS )
				&& factory.getSessionFactoryOptions().isGetGeneratedKeysEnabled() ) {
			return new GetGeneratedKeysDelegate( persister, false, timing );
		}
		else if ( supportsReturning( dialect, timing ) && noCustomSql( persister, timing ) ) {
			return new InsertReturningDelegate( persister, timing );
		}
		else if ( timing == EventType.INSERT
					&& persister.getNaturalIdentifierProperties() != null
					&& !persister.isNaturalIdentifierInsertGenerated() ) {
			return new UniqueKeySelectingDelegate( persister, getNaturalIdPropertyNames( persister ), timing );
		}
		return null;
	}

	private static List<? extends ModelPart> generatedIdentifierModelParts(
			CompositeIdentifierMapping compositeIdentifier,
			boolean[] generatedColumns) {
		final List<ModelPart> modelParts = new ArrayList<>();
		collectGeneratedIdParts(
				compositeIdentifier.getEmbeddableTypeDescriptor(),
				generatedColumns,
				0,
				modelParts
		);
		return modelParts;
	}

	private static List<? extends ModelPart> expandCompositeIdentifierGeneratedParts(
			EntityPersister persister,
			List<? extends ModelPart> generatedProperties) {
		if ( !generatedProperties.isEmpty()
				&& persister.getIdentifierMapping() instanceof CompositeIdentifierMapping compositeIdentifier
				&& persister.getGenerator() instanceof CompositeNestedGeneratedValueGenerator compositeGenerator ) {
			final boolean[] generatedColumns =
					compositeGenerator.getGeneratedOnExecutionColumnInclusions();
			if ( generatedColumns != null ) {
				return needsExpansion( generatedProperties )
						? expand( generatedProperties, compositeIdentifier, generatedColumns )
						: generatedProperties;
			}
		}
		return generatedProperties;
	}

	private static List<ModelPart> expand(
			List<? extends ModelPart> generatedProperties,
			CompositeIdentifierMapping compositeIdentifier,
			boolean[] generatedColumns) {
		final List<ModelPart> expanded = new ArrayList<>( generatedProperties.size() );
		for ( var part : generatedProperties ) {
			if ( part.isEntityIdentifierMapping()
					&& part instanceof CompositeIdentifierMapping ) {
				expanded.addAll( generatedIdentifierModelParts( compositeIdentifier, generatedColumns ) );
			}
			else {
				expanded.add( part );
			}
		}
		return expanded;
	}

	private static boolean needsExpansion(List<? extends ModelPart> generatedProperties) {
		for ( var part : generatedProperties ) {
			if ( part.isEntityIdentifierMapping()
					&& part instanceof CompositeIdentifierMapping ) {
				return true;
			}
		}
		return false;
	}

	private static int collectGeneratedIdParts(
			EmbeddableMappingType embeddableMapping,
			boolean[] generatedColumns,
			int offset,
			List<ModelPart> modelParts) {
		final var attributeMappings = embeddableMapping.getAttributeMappings();
		int position = offset;
		for ( int i = 0; i < attributeMappings.size(); i++ ) {
			final var attributeMapping = attributeMappings.get( i );
			final int span = attributeMapping.getJdbcTypeCount();
			if ( hasGeneratedColumns( generatedColumns, position, span ) ) {
				final var basicPart = attributeMapping.asBasicValuedModelPart();
				if ( basicPart != null ) {
					modelParts.add( basicPart );
					position += span;
				}
				else if ( attributeMapping instanceof EmbeddableValuedModelPart embeddablePart ) {
					position = collectGeneratedIdParts(
							embeddablePart.getEmbeddableTypeDescriptor(),
							generatedColumns,
							position,
							modelParts
					);
				}
				else {
					throw new UnsupportedOperationException(
							"Unsupported generated ModelPart: " + attributeMapping.getPartName()
					);
				}
			}
			else {
				position += span;
			}
		}
		return position;
	}

	private static boolean hasGeneratedColumns(boolean[] generatedColumns, int start, int span) {
		if ( generatedColumns != null ) {
			final int end = Math.min( generatedColumns.length, start + span );
			for ( int i = start; i < end; i++ ) {
				if ( generatedColumns[i] ) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean supportsReturning(Dialect dialect, EventType timing) {
		final var generatedValuesSupport = dialect.getGeneratedValuesSupport();
		return generatedValuesSupport.supports(
				timing == EventType.INSERT
						? GeneratedValuesSupport.Capability.INSERT_RETURNING
						: GeneratedValuesSupport.Capability.UPDATE_RETURNING
		);
	}

	public static boolean noCustomSql(EntityPersister persister, EventType timing) {
		final var identifierTable = persister.getIdentifierTableMapping();
		final var mutationDetails =
				timing == EventType.INSERT
						? identifierTable.getInsertDetails()
						: identifierTable.getUpdateDetails();
		return mutationDetails.getCustomSql() == null;
	}

	/**
	 * Copy a generated value of a mutable attribute, for example an embeddable,
	 * into the instance the entity already holds, so that references to that
	 * instance remain valid. Only values mapped to columns of the entity are
	 * copied, leaving collections and inverse associations of an embeddable
	 * as they are.
	 *
	 * @return the value to assign to the attribute of the entity
	 */
	public static @Nullable Object copyGeneratedValue(
			Type type,
			@Nullable Object generatedValue,
			@Nullable Object currentValue,
			Object entity,
			SharedSessionContractImplementor session) {
		return currentValue == null
				? generatedValue
				: type.replace( generatedValue, currentValue, session, entity, new IdentityHashMap<>(), FROM_PARENT );
	}
}
