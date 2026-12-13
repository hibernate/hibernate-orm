package org.hibernate.tool.schema.internal;

import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;

import org.hibernate.binder.internal.TenantIdBinder;
import org.hibernate.boot.Metadata;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.jdbc.Work;
import org.hibernate.resource.transaction.spi.DdlTransactionIsolator;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.internal.exec.JdbcContext;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.EncryptionKeyRotator;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.TargetDescriptor;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectJavaType;

import static org.hibernate.boot.model.naming.Identifier.toIdentifier;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_KEY_UPGRADE_TENANT;
import static org.hibernate.dialect.rowsecurity.spi.TenantIdentifierSource.DATABASE_USER;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

final class EncryptionKeyRotatorImpl implements EncryptionKeyRotator {
	private final HibernateSchemaManagementTool tool;
	private final SchemaFilter filter;

	EncryptionKeyRotatorImpl(HibernateSchemaManagementTool tool, SchemaFilter filter) {
		this.tool = tool;
		this.filter = filter;
	}

	@Override
	public void doRotation(
			Action action,
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher inclusionFilter,
			TargetDescriptor targetDescriptor
	) {
		if ( !targetDescriptor.getTargetTypes().equals( EnumSet.of( TargetType.DATABASE ) ) ) {
			throw new SchemaManagementException( "Key rotation requires the database target alone" );
		}
		final var settings = options.getConfigurationValues();
		final var registry = tool.getServiceRegistry();
		final var tenancy = registry.requireService( MultiTenancy.class );
		final var type = tenantType( metadata );
		final var identifier = settings.get( HBM2DDL_KEY_UPGRADE_TENANT );
		final var tenantId = identifier instanceof String text && !type.isInstance( text )
				? type.fromString( text )
				: identifier;
		final var resolver = tenancy.getTenantIdentifierResolver();
		if ( tenantId != null && resolver != null && resolver.isRoot( tenantId ) ) {
			throw new SchemaManagementException( "A root tenant cannot re-encrypt tenant-specific encrypted columns" );
		}
		final var setup = tenantId == null ? null
				: tenantSetup( metadata, settings, tenancy, type.toString( tenantId ) );
		final var rotation = new EncryptionKeyRotation(
				action,
				metadata,
				settings,
				filter,
				inclusionFilter,
				tenantId,
				type
		);
		checkProvidedConnection( settings );
		final var jdbc = tool.resolveJdbcContext( settings, tenantId );
		// An explicitly supplied connection is reserved for the auto-commit work.
		final Supplier<DdlTransactionIsolator> coordinator = () -> tool.getDdlTransactionIsolator(
				HibernateSchemaManagementTool.providedConnection( settings ) == null
						? jdbc
						: tool.resolveJdbcContext( Map.of(), tenantId )
		);
		try ( var isolator = tool.getDdlTransactionIsolator( jdbc ) ) {
			final var connection = isolator.getIsolatedConnection();
			final var check = metadata.getDatabase().getDialect().getEncryptionSupport().getConnectionCheck();
			if ( action == Action.EXECUTE_KEY_ROTATION && check != null ) {
				check.execute( connection );
			}
			final var mapper = tenancy.getTenantSchemaMapper();
			if ( tenantId != null && mapper != null && !handlesSchema( jdbc ) ) {
				final var initial = connection.getSchema();
				final var helper = metadata.getDatabase().getJdbcEnvironment().getIdentifierHelper();
				connection.setSchema( helper.toMetaDataSchemaName( toIdentifier( mapper.schemaName( tenantId ) ) ) );
				try {
					rotation.execute( connection, setup, coordinator );
				}
				finally {
					connection.setSchema( initial );
				}
			}
			else {
				rotation.execute( connection, setup, coordinator );
			}
		}
		catch (SQLException e) {
			throw jdbc.getSqlExceptionHelper().convert( e, "Could not rotate encryption key" );
		}
	}

	private static boolean handlesSchema(JdbcContext jdbc) {
		return jdbc.getJdbcConnectionAccess() instanceof TenantJdbcConnectionAccess access
				&& access.handlesConnectionSchema();
	}

	private static JavaType<Object> tenantType(Metadata metadata) {
		final var definition = metadata.getFilterDefinitions().get( TenantIdBinder.FILTER_NAME );
		if ( definition == null ) {
			return ObjectJavaType.INSTANCE;
		}
		final var mapping = definition.getParameterJdbcMapping( TenantIdBinder.PARAMETER_NAME );
		//noinspection unchecked
		return (JavaType<Object>) mapping.getJavaTypeDescriptor();
	}

	private static @Nullable Work tenantSetup(
			Metadata metadata,
			Map<String, Object> settings,
			MultiTenancy tenancy,
			String tenant
	) {
		final var security = metadata.getDatabase().getDialect().getRowLevelSecurity();
		if ( metadata.getFilterDefinitions().containsKey( TenantIdBinder.FILTER_NAME )
				&& getBoolean( MULTI_TENANT_RLS_ENABLED, settings, true )
				&& security.supportsRowLevelSecurity()
				&& ( tenancy.getTenantCredentialsMapper() == null || !security.supportsTenantIdentifierSource( DATABASE_USER ) ) ) {
			return connection -> security.setTenantIdentifier( connection, tenant, false );
		}
		return null;
	}

	private static void checkProvidedConnection(Map<String, Object> settings) {
		// Check before the schema tool switches to auto-commit and commits the caller's work.
		final var connection = HibernateSchemaManagementTool.providedConnection( settings );
		try {
			if ( connection != null && !connection.getAutoCommit() ) {
				throw new SchemaManagementException( "Key rotation requires a dedicated auto-commit connection" );
			}
		}
		catch (SQLException e) {
			throw new SchemaManagementException( "Cannot determine auto-commit mode for key rotation", e );
		}
	}
}
