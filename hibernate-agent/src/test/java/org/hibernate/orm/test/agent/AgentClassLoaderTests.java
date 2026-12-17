package org.hibernate.orm.test.agent;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests where the Java agent finds the Hibernate which performs the
/// enhancement. The JVM running these tests was started with the agent and no
/// arguments.
///
/// @author Steve Ebersole
public class AgentClassLoaderTests {

	/// The layout of an executable jar which carries its libraries inside:
	/// neither the system class loader nor any other parent can see Hibernate.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void hibernateVisibleOnlyToTheDefiningLoader() throws Exception {
		final var urls = new ArrayList<URL>();
		for ( var entry : Files.readAllLines( Path.of( System.getProperty( "hibernate.agent.test.classpath.file" ) ) ) ) {
			urls.add( Path.of( entry ).toUri().toURL() );
		}
		try ( var loader = new URLClassLoader( urls.toArray( URL[]::new ), ClassLoader.getPlatformClassLoader() ) ) {
			final var entity = loader.loadClass( Solo.class.getName() );
			final var managedEntity = loader.loadClass( ManagedEntity.class.getName() );

			// a Hibernate of its own, not the one this test runs with
			assertThat( managedEntity ).isNotSameAs( ManagedEntity.class );
			assertThat( managedEntity.getClassLoader() ).isSameAs( loader );
			assertThat( entity.getClassLoader() ).isSameAs( loader );
			assertThat( managedEntity.isAssignableFrom( entity ) ).isTrue();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void loaderWhichCannotSeeHibernate() throws Exception {
		final var records = new ArrayList<LogRecord>();
		final var handler = new Handler() {
			@Override
			public void publish(LogRecord record) {
				synchronized ( records ) {
					records.add( record );
				}
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};
		handler.setLevel( Level.ALL );
		// the agent has no dependencies, and logs through the JDK
		final var logger = Logger.getLogger( "org.hibernate.agent" );
		final var previousLevel = logger.getLevel();
		logger.setLevel( Level.ALL );
		logger.addHandler( handler );
		try {
			final var classes = Solo.class.getProtectionDomain().getCodeSource().getLocation();
			try ( var loader = new URLClassLoader( new URL[] { classes }, ClassLoader.getPlatformClassLoader() ) ) {
				final var entity = loader.loadClass( Solo.class.getName() );

				assertThat( entity.getClassLoader() ).isSameAs( loader );
				assertThat( entity.getInterfaces() ).isEmpty();
				assertThat( List.of( entity.getDeclaredFields() ) )
						.extracting( "name" )
						.containsExactlyInAnyOrder( "id", "name" );
			}
		}
		finally {
			logger.removeHandler( handler );
			logger.setLevel( previousLevel );
		}

		assertThat( records )
				.anyMatch( record -> record.getLevel() == Level.FINE
						&& record.getMessage().startsWith( "No Hibernate with agent support is visible to class loader" ) );
		assertThat( records ).allMatch( record -> record.getLevel().intValue() < Level.INFO.intValue() );
	}

	@Entity(name = "Solo")
	public static class Solo {
		@Id
		private Long id;
		private String name;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
