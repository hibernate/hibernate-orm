package org.hibernate.boot.spi;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.Incubating;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptions;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.PreparedGenerator;
import org.hibernate.metamodel.mapping.DiscriminatorType;
import org.hibernate.jpa.boot.spi.PersistenceUnitCallbackDefinition;
import org.hibernate.query.named.spi.NamedObjectRepository;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.type.spi.TypeConfiguration;


/**
 * The SPI-level {@link Metadata} contract.
 *
 * @author Steve Ebersole
 *
 * @since 5.0
 */
public interface MetadataImplementor extends Metadata {
	/**
	 * Access to the options used to build this {@code Metadata}
	 *
	 * @return The {@link MappingResolutionOptions}
	 */
	MappingResolutionOptions getMappingResolutionOptions();

	/**
	 * Access to the {@link TypeConfiguration} belonging to the {@link BootstrapContext}
	 */
	TypeConfiguration getTypeConfiguration();

	/**
	 * Access to the resolved {@link SqmFunctionRegistry}.
	 */
	SqmFunctionRegistry getFunctionRegistry();

	/**
	 * Build the repository of named queries, named result set mappings,
	 * and named entity graphs.
	 */
	NamedObjectRepository buildNamedQueryRepository();

	/**
	 * Access to the {@link PersistenceUnitCallbackDefinition}s belonging to the {@link BootstrapContext}
	 *
	 * @since 8.0
	 */
	List<PersistenceUnitCallbackDefinition> getPersistenceUnitLifecycleCallbackDefinitions();

	@Incubating(since = "6.2")
	void orderColumns(boolean forceOrdering);

	/**
	 * Validates the boot model.
	 *
	 * @throws MappingException if a mapping is invalid
	 * @throws org.hibernate.bytecode.enhance.VersionMismatchException if a
	 * class of the model was bytecode enhanced by a version of Hibernate
	 * other than the one in use
	 * @throws org.hibernate.bytecode.enhance.InconsistentEnhancementException if
	 * classes of the model which are used together were bytecode enhanced with
	 * options which do not work together
	 */
	void validate() throws MappingException;

	Set<MappedSuperclass> getMappedSuperclassMappingsCopy();

	void initSessionFactory(SessionFactoryImplementor sessionFactoryImplementor);

	void visitRegisteredComponents(Consumer<Component> consumer);

	Component getGenericComponent(Class<?> componentClass);

	DiscriminatorType<?> resolveEmbeddableDiscriminatorType(Class<?> embeddableClass, Supplier<DiscriminatorType<?>> supplier);

	/**
	 * Consume an identifier generator prepared while the relational model was
	 * finalized for the named root entity.
	 */
	default PreparedGenerator<?> consumePreparedEntityIdentifierGenerator(String rootEntityName) {
		return null;
	}

	/**
	 * Consume an identifier generator prepared while the relational model was
	 * finalized for the named collection role.
	 */
	default PreparedGenerator<?> consumePreparedCollectionIdentifierGenerator(String collectionRole) {
		return null;
	}

	/**
	 * Consume a value generator prepared while the relational model was
	 * finalized for the given applied property role.
	 */
	default PreparedGenerator<?> consumePreparedValueGenerator(MappingRole propertyRole) {
		return null;
	}

}
