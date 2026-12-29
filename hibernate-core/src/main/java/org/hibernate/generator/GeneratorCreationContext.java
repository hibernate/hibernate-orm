package org.hibernate.generator;

import java.util.Properties;

import org.hibernate.Incubating;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.id.IdentifierGeneratorHelper;
import org.hibernate.id.enhanced.ImplicitDatabaseObjectNamingStrategy;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.Type;

import static org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl.fromExplicit;

/**
 * Access to information useful during {@linkplain Generator} creation and initialization.
 *
 * @see AnnotationBasedGenerator
 * @see org.hibernate.id.Configurable#configure(GeneratorCreationContext, Properties)
 *
 * @since 6.2
 */
@Incubating(since = "6.2")
public interface GeneratorCreationContext {
	/**
	 * View of the relational database objects (tables, sequences, etc.)
	 * and namespaces (catalogs and schemas). Generators may add new
	 * tables or sequences to the returned {@link Database}.
	 */
	Database getDatabase();

	/**
	 * Access to available services.
	 */
	ServiceRegistry getServiceRegistry();

	/**
	 * The default catalog name, if one.
	 */
	String getDefaultCatalog();

	/**
	 * The default schema name, if one.
	 */
	String getDefaultSchema();

	/**
	 * Mapping details for the entity.
	 */
	PersistentClass getPersistentClass();

	/**
	 * Mapping details for the root of the {@linkplain #getPersistentClass() entity} hierarchy.
	 */
	RootClass getRootClass();

	/**
	 * The entity identifier or id-bag property details.
	 */
	Property getProperty();

	/**
	 * The identifier.
	 */
	Value getValue();

	/**
	 * Mapping details for the identifier type.
	 */
	default Type getType() {
		return getProperty().getType();
	}

	/**
	 * The {@link SqlStringGenerationContext} to use when generating SQL.
	 */
	default SqlStringGenerationContext getSqlStringGenerationContext() {
		final var database = getDatabase();
		return fromExplicit( database.getJdbcEnvironment(), database, getDefaultCatalog(), getDefaultSchema() );
	}

	/**
	 * Access to the {@link MemberDetails}.
	 *
	 * @since 7.3
	 */
	default MemberDetails getMemberDetails() {
		return null;
	}

	/**
	 * The {@link ImplicitDatabaseObjectNamingStrategy} to use when the generator
	 * does not specify an explicit name for its sequence or table.
	 *
	 * @see org.hibernate.boot.spi.MetadataBuildingOptions#getImplicitDatabaseObjectNamingStrategy()
	 *
	 * @since 8.1
	 */
	default ImplicitDatabaseObjectNamingStrategy getImplicitDatabaseObjectNamingStrategy() {
		return IdentifierGeneratorHelper.getNamingStrategy( getServiceRegistry() );
	}

}
