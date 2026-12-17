package org.hibernate.agent;

import java.io.File;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.xml.parsers.DocumentBuilderFactory;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests what is published as the Java agent. The JVM puts the jar on the
/// system class path, where nothing else of the application may be, so it must
/// need nothing but the JDK.
///
/// @author Steve Ebersole
public class AgentArtifactTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void pomDeclaresNoDependencies() throws Exception {
		final var pom = DocumentBuilderFactory.newInstance().newDocumentBuilder()
				.parse( new File( System.getProperty( "hibernate.agent.pom" ) ) );

		assertThat( pom.getElementsByTagName( "artifactId" ).item( 0 ).getTextContent() ).isEqualTo( "hibernate-agent" );
		assertThat( pom.getElementsByTagName( "dependency" ).getLength() ).isZero();
		assertThat( pom.getElementsByTagName( "dependencyManagement" ).getLength() ).isZero();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void jarHoldsOnlyTheAgent() throws Exception {
		try ( var jar = new JarFile( System.getProperty( "hibernate.agent.jar" ) ) ) {
			assertThat( jar.stream().filter( entry -> !entry.isDirectory() ).map( JarEntry::getName ) )
					.isNotEmpty()
					.allMatch( name -> name.startsWith( "org/hibernate/agent/" ) || name.startsWith( "META-INF/" ) );
			assertThat( jar.getEntry( "org/hibernate/agent/HibernateAgent.class" ) ).isNotNull();

			final var attributes = jar.getManifest().getMainAttributes();
			assertThat( attributes.getValue( "Premain-Class" ) ).isEqualTo( HibernateAgent.class.getName() );
			assertThat( attributes.getValue( "Automatic-Module-Name" ) ).isEqualTo( "org.hibernate.orm.agent" );
			assertThat( attributes.getValue( "Agent-Class" ) ).isNull();
			assertThat( attributes.getValue( "Launcher-Agent-Class" ) ).isNull();
			assertThat( attributes.getValue( "Can-Retransform-Classes" ) ).isNull();
			assertThat( attributes.getValue( "Can-Redefine-Classes" ) ).isNull();
		}
	}
}
