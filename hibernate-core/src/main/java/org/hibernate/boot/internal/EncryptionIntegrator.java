package org.hibernate.boot.internal;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.serial.internal.MappingModelGraphIndex;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.encryption.internal.EncryptionKeys;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.encryption.internal.EncryptionPlan;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.mapping.Column;
import org.hibernate.metamodel.internal.RuntimeMappingHandoff;

/// Collect encrypted attributes during binding. Plan their indexes and derive
/// shared keys when building a session factory, before creating the runtime model.
///
/// @author Steve Ebersole
public final class EncryptionIntegrator implements Integrator {
	/// Prepare runtime transformers from the explicit completed mapping declarations.
	public static Map<Class<? extends Extension>, Extension> prepare(
			MetadataImplementor metadata,
			RuntimeMappingHandoff handoff,
			Map<Class<? extends Extension>, Extension> bootstrapExtensions
	) {
		final var extensions = new HashMap<>( bootstrapExtensions );
		extensions.remove( EncryptionMetadata.class );
		final var encryption = new EncryptionMetadata();
		final var graph = MappingModelGraphIndex.from( metadata );
		final var remaining = new HashMap<>( handoff.encryptionDeclarations() );
		for ( var entry : graph.basicValuesByRole().entrySet().stream()
				.sorted( Comparator.comparing( item -> item.getKey().getFullPath() ) ).toList() ) {
			final var role = entry.getKey();
			final var values = entry.getValue();
			for ( var value : values ) {
				if ( value.getColumn() instanceof Column column
						&& column.getValueTransformerFactory() instanceof EncryptionMapping mapping ) {
					final var indexColumn = mapping.indexColumn();
					if ( value.getColumnSpan() != 1 || column.getIndexColumn() != indexColumn
							|| indexColumn != null && value.getColumnContainer().requireTable().getColumns().stream()
									.noneMatch( candidate -> candidate == indexColumn ) ) {
						throw new IllegalStateException( "Encryption application has a noncanonical index column for role " + role );
					}
					if ( value.getResolution().getJdbcType() != mapping.jdbcType() ) {
						throw new IllegalStateException( "Encryption JDBC type does not match mapping role " + role );
					}
					final var declaration = handoff.encryptionDeclarations().get( role );
					if ( !mapping.declaration().equals( declaration ) ) {
						throw new IllegalStateException( "Encryption declaration does not match mapping role " + role );
					}
					remaining.remove( role );
					encryption.mappings.add( mapping );
				}
			}
		}
		if ( !remaining.isEmpty() ) {
			throw new IllegalStateException( "Encryption declarations reference missing mappings: " + remaining.keySet() );
		}
		if ( !encryption.mappings.isEmpty() ) {
			extensions.put( EncryptionMetadata.class, new EncryptionMetadata( encryption.mappings ) );
		}
		return Map.copyOf( extensions );
	}

	private static final class EncryptionMetadata implements Extension {
		private final Set<EncryptionMapping> mappings;

		private EncryptionMetadata() {
			mappings = new LinkedHashSet<>();
		}

		private EncryptionMetadata(Set<EncryptionMapping> mappings) {
			this.mappings = Collections.unmodifiableSet( new LinkedHashSet<>( mappings ) );
		}
	}

	public static void registerMapping(BootstrapContext context, EncryptionMapping mapping) {
		context.getOrCreateExtension( EncryptionMetadata.class, EncryptionMetadata::new )
				.mappings.add( mapping );
	}

	@Override
	public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
		final var encryption = context.getExtension( EncryptionMetadata.class );
		if ( encryption != null ) {
			final var plan = factory.getOrCreateExtension(
					EncryptionPlan.class,
					() -> new EncryptionPlan( metadata, factory, encryption.mappings )
			);
			factory.getOrCreateExtension( EncryptionKeys.class, () -> new EncryptionKeys( factory, plan ) );
		}
	}
}
