package org.hibernate.tool.hbm2ddl;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Properties;

import jakarta.annotation.Nullable;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.spi.SchemaManagementException;

/// Bootstrap schema management from the application's mappings and runtime
/// classpath, independently of the build tool's own class loader.
public final class KeyRotation {
	private KeyRotation() {
	}

	public static void execute(
			Action action,
			@Nullable String persistenceUnit,
			List<String> managedClasses,
			@Nullable File propertiesFile,
			@Nullable String tenant,
			Iterable<File> classpath
	) throws IOException {
		if ( action != Action.BEGIN_KEY_ROTATION
				&& action != Action.EXECUTE_KEY_ROTATION
				&& action != Action.END_KEY_ROTATION ) {
			throw new IllegalArgumentException( "Expected begin-key-rotation, execute-key-rotation, or end-key-rotation" );
		}
		if ( ( persistenceUnit == null || persistenceUnit.isBlank() ) == managedClasses.isEmpty() ) {
			throw new IllegalArgumentException( "Specify either persistenceUnit or managedClasses" );
		}

		final var properties = new Properties();
		if ( propertiesFile != null ) {
			try ( var input = Files.newInputStream( propertiesFile.toPath() ) ) {
				properties.load( input );
			}
		}

		final var urls = new ArrayList<URL>();
		for ( var entry : classpath ) {
			urls.add( entry.toURI().toURL() );
		}
		final var thread = Thread.currentThread();
		final var original = thread.getContextClassLoader();
		try ( var loader = new URLClassLoader( urls.toArray( URL[]::new ), KeyRotation.class.getClassLoader() ) ) {
			thread.setContextClassLoader( loader );
			final var export = new SchemaExport().setTenantIdentifier( tenant );
			if ( managedClasses.isEmpty() ) {
				new Provider().execute( persistenceUnit, properties, export, action );
			}
			else {
				try ( var registry = new StandardServiceRegistryBuilder().applySettings( properties ).build() ) {
					final var sources = new MetadataSources( registry );
					managedClasses.forEach( sources::addAnnotatedClassName );
					execute( export, action, (MetadataImplementor) sources.buildMetadata() );
				}
			}
		}
		finally {
			thread.setContextClassLoader( original );
		}
	}

	// Run only the requested action, even when the application configures
	// other schema actions for individual mapping contributors.
	private static void execute(SchemaExport export, Action action, MetadataImplementor metadata) {
		metadata.orderColumns( false );
		metadata.validate();
		final var database = EnumSet.of( TargetType.DATABASE );
		export.execute( database, SchemaExport.Action.valueOf( action.name() ), metadata );
	}

	private static class Provider extends HibernatePersistenceProvider {
		void execute(
				String persistenceUnit,
				Properties properties,
				SchemaExport export,
				Action action
		) {
			final var builder = getEntityManagerFactoryBuilderOrNull( persistenceUnit, properties );
			if ( builder == null ) {
				throw new SchemaManagementException( "Unknown Hibernate persistence unit: " + persistenceUnit );
			}
			try {
				KeyRotation.execute( export, action, builder.metadata() );
			}
			finally {
				builder.cancel();
			}
		}
	}
}
