package org.hibernate.agent;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Guards against a deadlock at class loading.
///
/// The agent looks for Hibernate on the thread which defines the first class
/// showing a need for enhancement, and other threads defining such a class wait
/// for the outcome. The lookup loads classes of its own. Were one of those a
/// class which shows a need for enhancement, a thread defining it would wait for
/// the lookup, while the lookup waits for that thread to finish defining it.
///
/// So no class loaded by the lookup may be one which starts a lookup. This is
/// checked with client enhancement asked for and every package in scope, which
/// is when the most classes start one.
///
/// @author Steve Ebersole
public class LookupSafetyTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void noClassLoadedByTheLookupStartsALookup() throws Exception {
		final var urls = new ArrayList<URL>();
		for ( var entry : Files.readAllLines( Path.of( System.getProperty( "hibernate.agent.test.classpath.file" ) ) ) ) {
			urls.add( Path.of( entry ).toUri().toURL() );
		}
		final var arguments = AgentArguments.parse( "client=true" );
		try ( var loader = new RecordingLoader( urls.toArray( URL[]::new ) ) ) {
			// what the agent does to look for Hibernate
			final var entry = Class.forName( AgentTransformer.ENTRY_CLASS, true, loader );
			final var delegate = entry.getMethod( AgentTransformer.ENTRY_METHOD, ClassLoader.class, Map.class )
					.invoke( null, loader, arguments.asMap() );
			assertThat( delegate ).isInstanceOf( BiFunction.class );

			final Set<String> loaded;
			synchronized ( loader.defined ) {
				loaded = new LinkedHashSet<>( loader.defined );
			}
			// a Hibernate of its own, so that every class the lookup needs was loaded here
			assertThat( entry.getClassLoader() ).isSameAs( loader );
			assertThat( loaded ).contains( AgentTransformer.ENTRY_CLASS ).hasSizeGreaterThan( 50 );

			final var transformer = new AgentTransformer( arguments );
			final var offenders = new ArrayList<String>();
			for ( var name : loaded ) {
				try ( var stream = loader.getResourceAsStream( name.replace( '.', '/' ) + ".class" ) ) {
					assertThat( stream ).as( name ).isNotNull();
					if ( transformer.triggersLookup( loader, name, stream.readAllBytes() ) ) {
						offenders.add( name );
					}
				}
			}
			assertThat( offenders )
					.as( "classes loaded while looking for Hibernate which would themselves start a lookup" )
					.isEmpty();
		}
	}

	/// Sees no class but those of the JDK through its parent, and remembers
	/// each class it defines.
	private static class RecordingLoader extends URLClassLoader {
		private final Set<String> defined = Collections.synchronizedSet( new LinkedHashSet<>() );

		RecordingLoader(URL[] urls) {
			super( urls, ClassLoader.getPlatformClassLoader() );
		}

		@Override
		protected Class<?> findClass(String name) throws ClassNotFoundException {
			final var found = super.findClass( name );
			defined.add( name );
			return found;
		}
	}
}
