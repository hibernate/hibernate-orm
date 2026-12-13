package org.hibernate.relational;

import java.util.concurrent.CompletionStage;

import jakarta.annotation.Nonnull;
import org.hibernate.Incubating;
import org.hibernate.tool.schema.spi.GeneratorSynchronizer;

/**
 * Allows programmatic {@linkplain #create schema export},
 * {@linkplain #validate schema validation},
 * {@linkplain #truncate data cleanup},
 * {@linkplain #populate data population}, and
 * {@linkplain #drop schema cleanup} as a convenience for
 * writing tests.
 *
 * @see org.hibernate.SessionFactory#getSchemaManager()
 *
 * @apiNote This interface was added to JPA 3.2 as
 * {@link jakarta.persistence.SchemaManager}, which it now inherits,
 * with a minor change to the naming of its operations. It is retained
 * for backward compatibility and as a place to define additional
 * operations like {@link #populate}, {@link #resynchronizeGenerators},
 * and {@link #forSchema}.
 *
 * @since 6.2
 * @author Gavin King
 */
@Incubating(since = "6.2")
public interface SchemaManager extends jakarta.persistence.SchemaManager {
	/**
	 * Truncate the database tables mapped by Hibernate entities, reset all associated
	 * {@linkplain jakarta.persistence.SequenceGenerator sequences} and tables backing
	 * {@linkplain jakarta.persistence.TableGenerator table generators}, and then
	 * reimport initial data from {@code /import.sql} and any other configured
	 * {@linkplain org.hibernate.cfg.AvailableSettings#JAKARTA_HBM2DDL_LOAD_SCRIPT_SOURCE
	 * load script}.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaTruncator}.
	 * <p>
	 * This operation does not affect the {@linkplain org.hibernate.Cache second-level cache}.
	 * Therefore, after calling {@code truncateMappedObjects()}, it might be necessary to
	 * also call {@link org.hibernate.Cache#evictAllRegions} to clean up data held in the
	 * second-level cache.
	 *
	 * @since 7.0
	 */
	@Override
	void truncate();

	/**
	 * Truncate the given database table, and reset any associated
	 * {@linkplain jakarta.persistence.SequenceGenerator sequence} or table backing a
	 * {@linkplain jakarta.persistence.TableGenerator table generator}.
	 * Do not repopulate the table.
	 * <p>
	 * This operation does not affect the {@linkplain org.hibernate.Cache second-level cache}.
	 * Therefore, after calling {@code truncate()}, it might be necessary to also call
	 * {@link org.hibernate.Cache#evictRegion(String)} to clean up data held in the
	 * second-level cache.
	 *
	 * @param tableName The name of the table to truncate, which must be a table mapped by
	 *                  some entity class or collection
	 *
	 * @since 7.2
	 */
	@Incubating(since = "8.0")
	void truncateTable(String tableName);

	/**
	 * Populate the database by executing {@code /import.sql} and any other configured
	 * {@linkplain org.hibernate.cfg.AvailableSettings#JAKARTA_HBM2DDL_LOAD_SCRIPT_SOURCE
	 * load script}.
	 * <p>
	 * This operation does not automatically resynchronize sequences or tables backing
	 * {@linkplain jakarta.persistence.TableGenerator table generators}, and so it might
	 * be necessary to call {@link #resynchronizeGenerators} after calling this method.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaPopulator}.
	 *
	 * @since 7.0
	 *
	 * @see org.hibernate.cfg.AvailableSettings#JAKARTA_HBM2DDL_LOAD_SCRIPT_SOURCE
	 */
	@Override
	void populate();

	/**
	 * Resynchronize {@linkplain jakarta.persistence.SequenceGenerator sequences} and
	 * {@linkplain jakarta.persistence.TableGenerator table-based generators} after
	 * importing entity data.
	 * <p>
	 * When data is imported to the database without the use of a Hibernate session,
	 * a database sequence might become stale with respect to the data in the table for
	 * which it is used to generate unique keys. This operation restarts every sequence
	 * so that the next generated unique key will be larger than the largest key
	 * currently in use. A similar phenomenon might occur for the database table backing
	 * a table-based generator, and so this operation also updates such tables.
	 * <p>
	 * Programmatic way to run {@link GeneratorSynchronizer}.
	 *
	 * @since 7.2
	 */
	@Incubating(since = "8.0")
	void resynchronizeGenerators();


	/**
	 * Create the coordination table and temporary columns used during key rotation,
	 * before rolling out the migration phase with both new and old keys active.
	 * This operation may be repeated and does not need the encryption keys.
	 * To prepare the schema without building a session factory, use the schema
	 * action {@link org.hibernate.tool.schema.Action#BEGIN_KEY_ROTATION}.
	 * <p>
	 * For schema-based or database-based multitenancy, the coordination table and
	 * temporary columns must be prepared independently by calling
	 * {@link #beginKeyRotation(Object)}.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> beginKeyRotation();

	/**
	 * Create the coordination table and temporary columns belonging to the tenant
	 * with the given id during key rotation, before rolling out the migration phase
	 * with both new and old keys active. This operation may be repeated and does
	 * not need the encryption keys.
	 * <p>
	 * This operation is only needed when schema-based or database-based multitenancy
	 * is in use.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> beginKeyRotation(@Nonnull Object tenantIdentifier);

	/**
	 * Re-encrypt existing {@linkplain org.hibernate.annotations.Encrypted encrypted}
	 * columns during key rotation, after rolling out the migration phase with both
	 * new and old keys active. Recomputes blind indexes and coordinates the switch to
	 * writing with the new key. Re-encrypts data in mapped audit and history tables.
	 * <p>
	 * With discriminator-based multitenancy, this operation re-encrypts data for all
	 * tenants. When row-level security is enabled, the JDBC connection must have the
	 * necessary permissions to re-encrypt data from all tenants. For schema-based or
	 * database-based multitenancy, the data for each tenant must be re-encrypted
	 * independently, by calling {@link #executeKeyRotation(Object)}.
	 * <p>
	 * This operation is called after every writing process is in the migration phase
	 * with both keys available.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> executeKeyRotation();

	/**
	 * Re-encrypt existing {@linkplain org.hibernate.annotations.Encrypted encrypted}
	 * columns belonging to the tenant with the given id during key rotation, after
	 * rolling out the migration phase with both new and old keys active.
	 * <p>
	 * With discriminator-based multitenancy, complete the key rotation with
	 * {@link #executeKeyRotation()} before retiring the old key.
	 * <p>
	 * This operation is called after every writing process is in the migration phase
	 * with both keys available.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> executeKeyRotation(@Nonnull Object tenantIdentifier);

	/**
	 * Drop the coordination table and temporary columns used during key rotation,
	 * after rolling out the post-migration phase with only the new key active. This
	 * step is completely optional. If the coordination table and temporary columns
	 * are never cleaned up, they can be reused during the next key rotation.
	 * <p>
	 * For schema-based or database-based multitenancy, the coordination table and
	 * temporary columns must be dropped independently by calling
	 * {@link #endKeyRotation(Object)}.
	 * <p>
	 * This operation is called after every writing process has completed its
	 * migration phase and the old key has been completely retired.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> endKeyRotation();

	/**
	 * Drop the coordination table and temporary columns belonging to the tenant
	 * with the given id during key rotation, after rolling out the post-migration
	 * phase with only the new key active. This step is completely optional. If the
	 * coordination table and temporary columns are never cleaned up, they can be
	 * reused during the next key rotation.
	 * <p>
	 * This operation is only needed when schema-based or database-based multitenancy
	 * is in use.
	 * <p>
	 * This operation is called after every writing process has completed its
	 * migration phase and the old key has been completely retired.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	CompletionStage<Void> endKeyRotation(@Nonnull Object tenantIdentifier);


	/**
	 * Obtain an instance which targets the given schema.
	 * <p>
	 * This is especially useful when using multiple schemas, for example, in
	 * {@linkplain org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_SCHEMA_MAPPER
	 * schema-based multitenancy}.
	 *
	 * @param schemaName The name of the schema to target
	 *
	 * @since 7.1
	 */
	@Incubating(since = "8.0")
	SchemaManager forSchema(String schemaName);

	/**
	 * Obtain an instance which targets the given catalog.
	 *
	 * @param catalogName The name of the catalog to target
	 *
	 * @since 7.1
	 */
	@Incubating(since = "8.0")
	SchemaManager forCatalog(String catalogName);

	//~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Deprecated operations

	/**
	 * Export database objects mapped by Hibernate entities, and then
	 * import initial data from {@code /import.sql} and any other configured
	 * {@linkplain org.hibernate.cfg.AvailableSettings#JAKARTA_HBM2DDL_LOAD_SCRIPT_SOURCE
	 * load script}.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaCreator}.
	 *
	 * @param createSchemas if {@code true}, attempt to create schemas,
	 *                      otherwise, assume the schemas already exist
	 *
	 * @apiNote This operation is a synonym for {@link #create}.
	 * @deprecated Use {@link #create} instead.
	 */
	@Deprecated(forRemoval = true, since = "8.0")
	void exportMappedObjects(boolean createSchemas);

	/**
	 * Drop database objects mapped by Hibernate entities, undoing the
	 * {@linkplain #exportMappedObjects previous export}.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaDropper}.
	 *
	 * @param dropSchemas if {@code true}, drop schemas,
	 *                    otherwise, leave them be
	 *
	 * @apiNote This operation is a synonym for {@link #drop}.
	 * @deprecated Use {@link #drop} instead.
	 */
	@Deprecated(forRemoval = true, since = "8.0")
	void dropMappedObjects(boolean dropSchemas);

	/**
	 * Validate that the database objects mapped by Hibernate entities
	 * have the expected definitions.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaValidator}.
	 *
	 * @apiNote This operation is a synonym for {@link #validate}.
	 * @deprecated Use {@link #validate} instead.
	 */
	@Deprecated(forRemoval = true, since = "8.0")
	void validateMappedObjects();

	/**
	 * Truncate the database tables mapped by Hibernate entities, reset all associated
	 * {@linkplain jakarta.persistence.SequenceGenerator sequences} and tables backing
	 * {@linkplain jakarta.persistence.TableGenerator table generators}, and then
	 * reimport initial data from {@code /import.sql} and any other configured
	 * {@linkplain org.hibernate.cfg.AvailableSettings#JAKARTA_HBM2DDL_LOAD_SCRIPT_SOURCE
	 * load script}.
	 * <p>
	 * Programmatic way to run {@link org.hibernate.tool.schema.spi.SchemaTruncator}.
	 * <p>
	 * This operation does not affect the {@linkplain org.hibernate.Cache second-level cache}.
	 * Therefore, after calling {@code truncateMappedObjects()}, it might be necessary to
	 * also call {@link org.hibernate.Cache#evictAllRegions} to clean up data held in the
	 * second-level cache.
	 *
	 * @apiNote This operation is a synonym for {@link #truncate}.
	 * @deprecated Use {@link #truncate} instead.
	 */
	@Deprecated(forRemoval = true, since = "8.0")
	void truncateMappedObjects();
}
