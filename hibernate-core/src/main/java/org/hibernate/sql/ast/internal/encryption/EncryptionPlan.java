package org.hibernate.sql.ast.internal.encryption;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;

/// Immutable mapping decisions for one session factory. The boot model and
/// its JDBC types never retain key versions, slots, or runtime indexes.
public final class EncryptionPlan implements Extension {
	record Attribute(int slot, boolean tenantSpecific, EncryptionTransformer transformer) {}

	final KeyVersions versions;
	final boolean separateSchemas;
	final List<String> sharedContexts;
	final List<String> tenantContexts;
	private final Map<EncryptionTransformer, Attribute> attributes;
	private final Set<String> tenantEntities;
	private final Set<String> tenantSuperclasses;

	public EncryptionPlan(
			Metadata metadata,
			SessionFactoryImplementor factory,
			Set<EncryptionTransformer> transformers
	) {
		versions = factory.getServiceRegistry().requireService( KeySource.class ).versions();
		final var dialect = factory.getJdbcServices().getDialect();
		if ( versions.next() != null && dialect.getKeyRotationSupport() == null ) {
			throw new MappingException( "Key rotation is not supported by " + dialect );
		}
		final var options = factory.getSessionFactoryOptions();
		separateSchemas = options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null;
		final var shared = new LinkedHashMap<String, Integer>();
		final var tenants = new LinkedHashMap<String, Integer>();
		final var attributes = new HashMap<EncryptionTransformer, Attribute>();
		final var tenantEntities = new HashSet<String>();
		final var tenantSuperclasses = new HashSet<String>();
		for ( var transformer : transformers ) {
			final var entity = metadata.getEntityBinding( transformer.entityName() );
			final boolean discriminator = entity.getTenantIdProperty() != null;
			final boolean tenantSpecific = separateSchemas || discriminator;
			final var contexts = tenantSpecific ? tenants : shared;
			final int slot = contexts.computeIfAbsent( transformer.context(), ignored -> contexts.size() );
			final var runtime = transformer.withIndexes( dialect, factory.getTypeConfiguration(), versions.next() != null );
			attributes.put( transformer, new Attribute( slot, tenantSpecific, runtime ) );
			if ( discriminator && tenantEntities.add( entity.getEntityName() ) ) {
				// Bulk mutations of a subclass also affect inherited encrypted attributes.
				for ( var subclass : entity.getSubclasses() ) {
					tenantEntities.add( subclass.getEntityName() );
				}
				// Updates are polymorphic, but inserts only target the named entity.
				for ( var type = entity.getSuperclass(); type != null; type = type.getSuperclass() ) {
					if ( type.getTenantIdProperty() != null ) {
						tenantSuperclasses.add( type.getEntityName() );
					}
				}
			}
		}
		sharedContexts = List.copyOf( shared.keySet() );
		tenantContexts = List.copyOf( tenants.keySet() );
		this.attributes = Map.copyOf( attributes );
		this.tenantEntities = Set.copyOf( tenantEntities );
		this.tenantSuperclasses = Set.copyOf( tenantSuperclasses );
	}

	Attribute attribute(EncryptionTransformer transformer) {
		return attributes.get( transformer );
	}

	/// Can this mutation affect tenant-specific encrypted attributes?
	public boolean requiresTenantValidation(String entityName, boolean polymorphic) {
		return tenantEntities.contains( entityName ) || polymorphic && tenantSuperclasses.contains( entityName );
	}
}
