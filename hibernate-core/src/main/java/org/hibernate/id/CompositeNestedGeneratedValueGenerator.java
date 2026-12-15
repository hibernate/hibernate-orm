package org.hibernate.id;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import org.hibernate.Internal;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.ExportableProducer;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.GenerationRequest;
import org.hibernate.generator.GenerationRequests;
import org.hibernate.generator.Generator;
import org.hibernate.generator.OnExecutionGenerator;
import org.hibernate.id.insert.InsertGeneratedIdentifierDelegate;
import org.hibernate.internal.util.collections.ArrayHelper;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.property.access.spi.Setter;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.ComponentType;
import org.hibernate.type.CompositeType;

import static org.hibernate.action.internal.DelayableEntityInsertAction.defaultedPrimitiveIds;
import static org.hibernate.generator.EventType.INSERT;

/**
 * For composite identifiers, defines a number of "nested" generations that
 * need to happen to "fill" the identifier property(s).
 * <p>
 * This generator is used implicitly for all composite identifier scenarios if an
 * explicit generator is not in place.  So it make sense to discuss the various
 * potential scenarios:<ul>
 * <li>
 * <i>"embedded" composite identifier</i> - this is possible only in HBM mappings
 * as {@code <composite-id/>} (notice the lack of both a name and class attribute
 * declarations).  The term {@link org.hibernate.mapping.Component#isEmbedded() "embedded"}
 * here refers to the Hibernate usage which is actually the exact opposite of the JPA
 * meaning of "embedded".  Essentially this means that the entity class itself holds
 * the named composite pk properties.  This is very similar to the JPA {@code @IdClass}
 * usage, though without a separate pk-class for loading.
 * </li>
 * <li>
 * <i>pk-class as entity attribute</i> - this is possible in both annotations ({@code @EmbeddedId})
 * and HBM mappings ({@code <composite-id name="idAttributeName" class="PkClassName"/>})
 * </li>
 * <li>
 * <i>"embedded" composite identifier with a pk-class</i> - this is the JPA {@code @IdClass} use case
 * and is only possible in annotations
 * </li>
 * </ul>
 * <p>
 * Most of the grunt work is done in {@link org.hibernate.mapping.Component}.
 *
 * @author Steve Ebersole
 */
@Internal
public class CompositeNestedGeneratedValueGenerator
		implements IdentifierGenerator, IdentifierGeneratorAggregator, OnExecutionGenerator, Serializable {
	/**
	 * Contract for declaring how to locate the context for sub-value injection.
	 */
	public interface GenerationContextLocator {
		/**
		 * Given the incoming object, determine the context for injecting back its generated
		 * id sub-values.
		 *
		 * @param session The current session
		 * @param incomingObject The entity for which we are generating id
		 *
		 * @return The injection context
		 */
		Object locateGenerationContext(SharedSessionContractImplementor session, Object incomingObject);
	}

	/**
	 * Contract for performing the actual sub-value generation, usually injecting it into the
	 * determined {@linkplain GenerationContextLocator#locateGenerationContext context}
	 */
	public interface GenerationPlan extends ExportableProducer {
		/**
		 * Initializes this instance, in particular pre-generates SQL as necessary.
		 * <p>
		 * This method is called after {@link #registerExportables(Database)}, before first use.
		 *
		 * @param context A context to help generate SQL strings
		 */
		void initialize(SqlStringGenerationContext context);

		/**
		 * Retrieve the generator for this generation plan
		 */
		BeforeExecutionGenerator getGenerator();

		/**
		 * Returns the {@link Setter injector} for the generated property.
		 * Used when the {@link CompositeType} is {@linkplain CompositeType#isMutable() mutable}.
		 *
		 * @see #getPropertyIndex()
		 */
		PropertyValueAccessor getInjector();

		/**
		 * Returns the index of the generated property.
		 * Used when the {@link CompositeType} is not {@linkplain CompositeType#isMutable() mutable}.
		 *
		 * @see #getInjector()
		 */
		int getPropertyIndex();
	}

	private final GenerationContextLocator generationContextLocator;
	private final ComponentType componentType;
	private final List<GenerationPlan> generationPlans = new ArrayList<>();
	private final List<Generator> generators;
	private final String[] columnValues;
	private final boolean[] columnInclusions;
	private final boolean[] generatedOnExecutionColumns;
	private final boolean hasOnExecutionGenerators;
	private final boolean hasIncludedColumns;
	private final boolean needsValueBinding;
	private final boolean hasAssignedValues;

	public CompositeNestedGeneratedValueGenerator(
			GenerationContextLocator generationContextLocator,
			ComponentType componentType) {
		this( generationContextLocator, componentType,
				List.of(), null, null, null );
	}

	// Used by Hibernate Reactive to override generation plans
	public CompositeNestedGeneratedValueGenerator(CompositeNestedGeneratedValueGenerator original, List<GenerationPlan> generationPlans) {
		this.generationContextLocator = original.generationContextLocator;
		this.componentType = original.componentType;
		this.generators = original.generators;
		this.columnValues = original.columnValues;
		this.columnInclusions = original.columnInclusions;
		this.generatedOnExecutionColumns = original.generatedOnExecutionColumns;
		this.hasOnExecutionGenerators = original.hasOnExecutionGenerators;
		this.hasIncludedColumns = original.hasIncludedColumns;
		this.needsValueBinding = original.needsValueBinding;
		this.hasAssignedValues = original.hasAssignedValues;
		this.generationPlans.addAll( generationPlans );
	}

	public CompositeNestedGeneratedValueGenerator(
			GenerationContextLocator generationContextLocator,
			ComponentType componentType,
			List<Generator> generators,
			String[] columnValues,
			boolean[] columnInclusions,
			boolean[] generatedOnExecutionColumns) {
		this.generationContextLocator = generationContextLocator;
		this.componentType = componentType;
		this.generators = generators == null ? List.of() : new ArrayList<>( generators );
		this.columnValues = columnValues;
		this.columnInclusions = columnInclusions;
		this.generatedOnExecutionColumns = generatedOnExecutionColumns;
		this.hasOnExecutionGenerators = hasOnExecutionGenerators( this.generators );
		this.hasIncludedColumns = hasIncludedColumns( columnInclusions );
		this.needsValueBinding = needsValueBinding( columnValues, columnInclusions );
		this.hasAssignedValues = generators.stream()
				.anyMatch( g -> g == null || g instanceof org.hibernate.generator.Assigned );
	}

	public void addGeneratedValuePlan(GenerationPlan plan) {
		generationPlans.add( plan );
	}

	public boolean hasAssignedValues() {
		return hasAssignedValues;
	}

	@Override
	public Object generate(SharedSessionContractImplementor session, Object object) {
		final Object context = generationContextLocator.locateGenerationContext( session, object );
		final Object result = context != null ? context : instantiateEmptyComposite();
		final var generatedValues = generatedValues( session, object, result );
		if ( generatedValues != null) {
			final var values = componentType.getPropertyValues( result );
			for ( int i = 0; i < generatedValues.size(); i++ ) {
				values[generationPlans.get( i ).getPropertyIndex()] = generatedValues.get( i );
			}
			return componentType.replacePropertyValues( result, values, session );
		}
		else {
			return result;
		}
	}

	@Override
	public @Nonnull Object[] generateBatch(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull GenerationRequests requests,
			@Nonnull EventType eventType) {
		final var descriptor = componentType.getMappingModelPart().getEmbeddableTypeDescriptor();
		final Object[] results = new Object[requests.size()];
		final Object[][] propertyValues = new Object[requests.size()][];
		final ArrayList<Integer>[] generationRequestIndexMapping = new ArrayList[generationPlans.size()];
		// Build result objects, extract property values and build an index mapping for generatedValues <=> results
		for ( int i = 0; i < results.length; i++ ) {
			final Object object = requests.get( i ).owner();
			final Object context = generationContextLocator.locateGenerationContext( session, object );
			results[i] = context != null ? context : instantiateEmptyComposite();
			propertyValues[i] = descriptor.getValues( results[i] );

			for ( int j = 0; j < generationPlans.size(); j++ ) {
				final var generationPlan = generationPlans.get( j );
				final var generator = generationPlan.getGenerator();
				// Only add index mappings if the generator shall run for this object
				// Pass the owning entity, just like the single-value generate() does
				if ( generator.getEventTypes().contains( eventType )
					&& generator.generatedBeforeExecution( object, session ) ) {
					final ArrayList<Integer> generationRequestMapping;
					if ( generationRequestIndexMapping[j] == null ) {
						generationRequestMapping = generationRequestIndexMapping[j] = new ArrayList<>( requests.size() );
					}
					else {
						generationRequestMapping = generationRequestIndexMapping[j];
					}
					generationRequestMapping.add( i );
				}
			}
		}
		for ( int i = 0; i < generationPlans.size(); i++ ) {
			final GenerationPlan generationPlan = generationPlans.get( i );
			if ( generationRequestIndexMapping[i] != null ) {
				// If the generator should be applied to at least one value, will be non-null
				// If we encounter size equals results size, we run the generator for every result,
				// so use null as sentinel to indicate this optimized case to avoid index lookups
				final int[] generatedValueMapping = generationRequestIndexMapping[i].size() == results.length
						? null
						: ArrayHelper.toIntArray( generationRequestIndexMapping[i] );
				// Run the batch generation for once
				final Object[] generatedValues = generationPlan.getGenerator().generateBatch(
						session,
						new CompositeGenerationRequests( requests, propertyValues, generatedValueMapping, generationPlan ),
						eventType
				);
				// Apply generated values into the property values arrays
				final int propertyIndex = generationPlan.getPropertyIndex();
				if ( generatedValueMapping == null ) {
					for ( int j = 0; j < propertyValues.length; j++ ) {
						propertyValues[j][propertyIndex] = generatedValues[j];
					}
				}
				else {
					for ( int j = 0; j < generatedValueMapping.length; j++ ) {
						propertyValues[generatedValueMapping[j]][propertyIndex] = generatedValues[j];
					}
				}
			}
		}
		if ( componentType.isMutable() ) {
			for ( int i = 0; i < results.length; i++ ) {
				descriptor.setValues( results[i], propertyValues[i] );
			}
		}
		else {
			// Build new components with the new property values as result
			final var valueAccess = new ValueAccess() {
				int index;
				@Override
				public Object[] getValues() {
					return propertyValues[index];
				}
			};
			final var instantiator = descriptor.getRepresentationStrategy()
					.getInstantiator();
			for ( ; valueAccess.index < results.length; valueAccess.index++ ) {
				results[valueAccess.index] = instantiator.instantiate( valueAccess );
			}
		}
		return results;
	}

	private record CompositeGenerationRequests(
			GenerationRequests requests,
			Object[][] propertyValues,
			int[] generationRequestIndexMapping,
			GenerationPlan generationPlan
	) implements GenerationRequests {
		@Override
		public int size() {
			return generationRequestIndexMapping == null ? requests.size() : generationRequestIndexMapping.length;
		}

		@Override
		public GenerationRequest get(int index) {
			final int idx = generationRequestIndexMapping == null ? index : generationRequestIndexMapping[index];
			return GenerationRequest.of(
					requests.get( idx ).owner(),
					generationPlan.getGenerator().allowAssignedIdentifiers()
						? propertyValues[idx][generationPlan.getPropertyIndex()]
						: null
			);
		}
	}

	@Override
	public boolean mayInsertAssociatedEntities() {
		for ( GenerationPlan generationPlan : generationPlans ) {
			if ( generationPlan.getGenerator().mayInsertAssociatedEntities() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public List<BeforeExecutionGenerator> resolveGenerationDependencies(RuntimeModelCreationContext context) {
		final List<BeforeExecutionGenerator> deps = new ArrayList<>();
		for ( GenerationPlan generationPlan : generationPlans ) {
			deps.addAll( generationPlan.getGenerator().resolveGenerationDependencies( context ) );
		}
		return deps;
	}

	@Override
	public boolean supportsBatchGeneration() {
		for ( GenerationPlan generationPlan : generationPlans ) {
			if ( generationPlan.getGenerator().supportsBatchGeneration() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public Class<?> getGeneratedType() {
		return componentType.getReturnedClass();
	}

	private Object instantiateEmptyComposite() {
		final var mappingModelPart = componentType.getMappingModelPart();
		final var embeddable = mappingModelPart.getEmbeddableTypeDescriptor();
		return embeddable.getRepresentationStrategy().getInstantiator()
				.instantiate( () -> defaultedPrimitiveIds( embeddable, embeddable ) );
	}

	private List<Object> generatedValues(SharedSessionContractImplementor session, Object object, Object context) {
		final boolean mutable = componentType.isMutable();
		final List<Object> generatedValues = mutable ? null : new ArrayList<>( generationPlans.size() );
		for ( var generationPlan : generationPlans ) {
			final Object value = generatedValue( session, object, context, generationPlan, mutable );
			if ( !mutable ) {
				generatedValues.add( value );
			}
		}
		return generatedValues;
	}

	private Object generatedValue(
			SharedSessionContractImplementor session,
			Object object,
			Object context,
			GenerationPlan generationPlan,
			boolean inject) {
		final var generator = generationPlan.getGenerator();
		final Object existingValue =
				componentType.getPropertyValue( context, generationPlan.getPropertyIndex(), session );
		if ( generator.generatedBeforeExecution( object, session ) ) {
			final Object currentValue = generator.allowAssignedIdentifiers() ? existingValue : null;
			final Object generatedValue = generator.generate( session, object, currentValue, INSERT );
			if ( inject ) {
				generationPlan.getInjector().set( context, generatedValue );
			}
			return generatedValue;
		}
		else {
			return existingValue;
		}
	}

	@Override
	public void registerExportables(Database database) {
		for ( var plan : generationPlans ) {
			plan.registerExportables( database );
		}
	}

	@Override
	public void initialize(SqlStringGenerationContext context) {
		for ( var plan : generationPlans ) {
			plan.initialize( context );
		}
	}

	@Override
	public boolean generatedOnExecution() {
		return hasOnExecutionGenerators;
	}

	@Override
	public boolean generatedOnExecution(Object entity, SharedSessionContractImplementor session) {
		for ( var generator : generators ) {
			if ( generator instanceof OnExecutionGenerator
					&& generator.generatesOnInsert()
					&& generator.generatedOnExecution( entity, session ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean generatedBeforeExecution(Object entity, SharedSessionContractImplementor session) {
		for ( var generator : generators ) {
			if ( generator instanceof BeforeExecutionGenerator
					&& generator.generatesOnInsert()
					&& generator.generatedBeforeExecution( entity, session ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean requiresGeneration(Object entity, Object currentValue, SharedSessionContractImplementor session) {
		if ( currentValue == null ) {
			return true;
		}
		final Object[] propertyValues = componentType.getPropertyValues( currentValue );
		for ( var plan : generationPlans ) {
			if ( plan.getGenerator().requiresGeneration( entity, propertyValues[plan.getPropertyIndex()], session ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean referenceColumnsInSql(Dialect dialect) {
		return hasIncludedColumns;
	}

	@Override
	public boolean referenceColumnsInSql(Dialect dialect, EventType eventType) {
		return eventType == EventType.INSERT && hasIncludedColumns;
	}

	@Override
	public boolean writePropertyValue() {
		return needsValueBinding;
	}

	@Override
	public boolean writePropertyValue(EventType eventType) {
		return eventType == EventType.INSERT && needsValueBinding;
	}

	@Override
	public InsertGeneratedIdentifierDelegate getGeneratedIdentifierDelegate(EntityPersister persister) {
		for ( var generator : generators ) {
			if ( generator instanceof PostInsertIdentifierGenerator postInsertIdentifierGenerator ) {
				final var delegate = postInsertIdentifierGenerator.getGeneratedIdentifierDelegate( persister );
				if ( delegate != null ) {
					return delegate;
				}
			}
		}
		return OnExecutionGenerator.super.getGeneratedIdentifierDelegate( persister );
	}

	@Override
	public String[] getReferencedColumnValues(Dialect dialect) {
		return columnValues;
	}

	@Override
	public String[] getReferencedColumnValues(Dialect dialect, EventType eventType) {
		return eventType == EventType.INSERT ? columnValues : null;
	}

	@Override
	public boolean[] getColumnInclusions(Dialect dialect, EventType eventType) {
		return eventType == EventType.INSERT ? columnInclusions : null;
	}

	// Used by Hibernate Reactive
	public List<GenerationPlan> getGenerationPlans() {
		return generationPlans;
	}

	// Used by Hibernate Reactive
	public GenerationContextLocator getGenerationContextLocator() {
		return generationContextLocator;
	}

	// Used by Hibernate Reactive
	public ComponentType getComponentType() {
		return componentType;
	}

	public boolean[] getGeneratedOnExecutionColumnInclusions() {
		return generatedOnExecutionColumns;
	}

	private static boolean hasOnExecutionGenerators(List<Generator> generators) {
		for ( var generator : generators ) {
			// A generator might implement both OnExecutionGenerator and BeforeExecutionGenerator
			// (for example, GenericGeneratorGeneration), so we need to check generatedOnExecution()
			if ( generator instanceof OnExecutionGenerator
					&& generator.generatesOnInsert()
					&& generator.generatedOnExecution() ) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasIncludedColumns(boolean[] columnInclusions) {
		if ( columnInclusions != null ) {
			for ( boolean columnInclusion : columnInclusions ) {
				if ( columnInclusion ) {
					return true;
				}
			}
		}
		return false;
	}


	private static boolean needsValueBinding(String[] columnValues, boolean[] columnInclusions) {
		if ( columnValues != null && columnInclusions != null ) {
			for ( int i = 0; i < columnValues.length; i++ ) {
				if ( columnInclusions[i] && "?".equals( columnValues[i] ) ) {
					return true;
				}
			}
		}
		return false;
	}
}
