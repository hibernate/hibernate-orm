package org.hibernate.encryption.internal;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer.Equality;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer.AdditionalWrite;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.ComponentType;
import org.hibernate.type.Type;

/// Immutable mapping decisions for one session factory. The boot model and
/// its JDBC types never retain key versions, slots, or runtime indexes.
public final class EncryptionPlan implements Extension {
	record Attribute(
			int slot,
			boolean tenantSpecific,
			@Nonnull String context,
			@Nullable Equality equality,
			@Nonnull List<AdditionalWrite> additionalWrites
	) implements OpaqueColumnValueTransformer {
		@Override
		public @Nonnull String getValueDescription() {
			return "encrypted attribute '" + context + "'";
		}

		@Override
		public @Nullable Equality getEqualityComparison() {
			return equality;
		}

		@Override
		public @Nonnull List<AdditionalWrite> getAdditionalWrites() {
			return additionalWrites;
		}
	}

	final @Nonnull KeyVersions versions;
	final boolean separateSchemas;
	final @Nonnull List<String> sharedContexts;
	final @Nonnull List<String> tenantContexts;
	private final @Nonnull Map<EncryptionMapping, Attribute> attributes;
	private final @Nonnull Set<String> tenantEntities;
	private final @Nonnull Set<String> tenantSuperclasses;
	private final @Nonnull Set<String> rotatingNaturalIds;

	public EncryptionPlan(
			@Nonnull Metadata metadata,
			@Nonnull SessionFactoryImplementor factory,
			@Nonnull Set<EncryptionMapping> mappings
	) {
		versions = factory.getServiceRegistry().requireService( KeySource.class ).versions();
		final var dialect = factory.getJdbcServices().getDialect();
		final boolean rotating = versions.next() != null;
		if ( rotating && dialect.getKeyRotationSupport() == null ) {
			throw new MappingException( "Key rotation is not supported by " + dialect );
		}
		final var options = factory.getSessionFactoryOptions();
		separateSchemas = options.isMultiTenancyEnabled() || options.getTenantSchemaMapper() != null;
		final var shared = new LinkedHashMap<String, Integer>();
		final var tenants = new LinkedHashMap<String, Integer>();
		final var attributes = new HashMap<EncryptionMapping, Attribute>();
		final var tenantEntities = new HashSet<String>();
		final var tenantSuperclasses = new HashSet<String>();
		for ( var mapping : mappings ) {
			final var entity = metadata.getEntityBinding( mapping.entityName() );
			final boolean discriminator = entity.getTenantIdProperty() != null;
			final boolean tenantSpecific = separateSchemas || discriminator;
			final var contexts = tenantSpecific ? tenants : shared;
			final int slot = contexts.computeIfAbsent( mapping.context(), ignored -> contexts.size() );
			final var attribute = mapping.createAttribute( slot, tenantSpecific, factory, rotating );
			attributes.put( mapping, attribute );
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
		rotatingNaturalIds = rotating ? encryptedNaturalIds( metadata ) : Set.of();
	}

	@Nonnull Attribute attribute(@Nonnull EncryptionMapping mapping) {
		return attributes.get( mapping );
	}

	/// Two generations of blind indexes may be in use by different nodes.
	/// Neither generation alone can observe every natural-id invalidation.
	public static boolean isRotatingNaturalId(@Nonnull EntityPersister persister) {
		final var plan = persister.getFactory().getExtension( EncryptionPlan.class );
		return plan != null && plan.rotatingNaturalIds.contains( persister.getRootEntityName() );
	}

	private static @Nonnull Set<String> encryptedNaturalIds(@Nonnull Metadata metadata) {
		final var roots = new HashSet<String>();
		for ( var entity : metadata.getEntityBindings() ) {
			if ( entity instanceof RootClass && entity.hasNaturalId() ) {
				for ( var property : entity.getProperties() ) {
					if ( property.isNaturalIdentifier() && isEncrypted( property.getType() ) ) {
						roots.add( entity.getEntityName() );
						break;
					}
				}
			}
		}
		return Set.copyOf( roots );
	}

	private static boolean isEncrypted(@Nonnull Type type) {
		if ( type instanceof ComponentType component ) {
			for ( var subtype : component.getSubtypes() ) {
				if ( isEncrypted( subtype ) ) {
					return true;
				}
			}
		}
		return type instanceof EncryptedBasicType<?>;
	}

	int cacheKeyVersion() {
		return versions.next() == null ? versions.current() : versions.next();
	}

	boolean canRead(int version) {
		return version == versions.current() || versions.next() != null && version == versions.next();
	}

	/// Can this mutation affect tenant-specific encrypted attributes?
	public boolean requiresTenantValidation(@Nonnull String entityName, boolean polymorphic) {
		return tenantEntities.contains( entityName ) || polymorphic && tenantSuperclasses.contains( entityName );
	}
}
