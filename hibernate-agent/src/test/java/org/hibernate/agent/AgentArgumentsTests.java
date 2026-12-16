package org.hibernate.agent;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Tests the arguments of the Java agent.
///
/// @author Steve Ebersole
public class AgentArgumentsTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void noArguments() {
		for ( var text : new String[] { null, "", "  " } ) {
			final var arguments = AgentArguments.parse( text );
			assertThat( arguments.asMap() ).isEmpty();
			assertThat( arguments.isInScope( "com.acme.Book" ) ).isTrue();
			assertThat( arguments.client() ).isFalse();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void everyArgument() {
		final var arguments = AgentArguments.parse(
				" include = com.acme , org.example ;exclude=com.acme.generated;client=true;onError=log" );

		assertThat( arguments.asMap() ).isEqualTo( Map.of(
				"include", "com.acme , org.example",
				"exclude", "com.acme.generated",
				"client", "true",
				"onError", "log"
		) );
		assertThat( arguments.client() ).isTrue();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void packagesIncludeTheirSubpackagesOnly() {
		final var arguments = AgentArguments.parse( "include=com.acme,org.example;exclude=com.acme.generated" );

		assertThat( arguments.isInScope( "com.acme.Book" ) ).isTrue();
		assertThat( arguments.isInScope( "com.acme.model.Book" ) ).isTrue();
		assertThat( arguments.isInScope( "org.example.Book" ) ).isTrue();
		assertThat( arguments.isInScope( "com.acmestore.Book" ) ).isFalse();
		assertThat( arguments.isInScope( "com.other.Book" ) ).isFalse();
		// exclusion wins
		assertThat( arguments.isInScope( "com.acme.generated.Book" ) ).isFalse();
		assertThat( arguments.isInScope( "com.acme.generated.deep.Book" ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void clientIsAFlag() {
		assertThat( AgentArguments.parse( "client=true" ).client() ).isTrue();
		assertThat( AgentArguments.parse( "client=false" ).client() ).isFalse();
		assertThat( AgentArguments.parse( "include=com.acme" ).client() ).isFalse();
	}

	static Stream<Arguments> invalidArguments() {
		return Stream.of(
				Arguments.of( "packages=com.acme", "unknown key 'packages'; expected one of include, exclude, client, onError" ),
				Arguments.of( "Include=com.acme", "unknown key 'Include'; expected one of include, exclude, client, onError" ),
				Arguments.of( "include=com.acme;include=org.example", "'include' is given more than once" ),
				Arguments.of( "include", "'include' is not of the form key=value" ),
				Arguments.of( "include=", "'include' has no value" ),
				Arguments.of( "include=com.acme,,org.example", "'include' has an empty item" ),
				Arguments.of( "include=com.acme,", "'include' has an empty item" ),
				Arguments.of( "include=com.acme;", "'' is not of the form key=value" ),
				Arguments.of( "client=com.acme", "'client' must be 'true' or 'false', but was 'com.acme'" ),
				Arguments.of( "client=TRUE", "'client' must be 'true' or 'false', but was 'TRUE'" ),
				Arguments.of( "onError=ignore", "'onError' must be 'fail' or 'log', but was 'ignore'" ),
				Arguments.of( "onError=fail,log", "'onError' must be 'fail' or 'log', but was 'fail,log'" )
		);
	}

	@ParameterizedTest
	@MethodSource("invalidArguments")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void invalidArguments(String text, String problem) {
		assertThatThrownBy( () -> AgentArguments.parse( text ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasMessage( "Invalid Hibernate agent arguments: " + problem );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void invalidArgumentsPreventTheJvmFromStarting() throws Exception {
		final var invalid = java( "=packages=com.acme" );
		assertThat( invalid.exitCode ).isNotZero();
		assertThat( invalid.output ).contains( "Invalid Hibernate agent arguments: unknown key 'packages'" );

		final var valid = java( "=include=com.acme;onError=log" );
		assertThat( valid.exitCode ).as( valid.output ).isZero();

		final var none = java( "" );
		assertThat( none.exitCode ).as( none.output ).isZero();
	}

	private record Result(int exitCode, String output) {
	}

	private static Result java(String agentArguments) throws Exception {
		final var java = new File( System.getProperty( "java.home" ), "bin/java" ).getPath();
		final var process = new ProcessBuilder(
				java,
				"-javaagent:" + System.getProperty( "hibernate.agent.jar" ) + agentArguments,
				"-version"
		).redirectErrorStream( true ).start();
		final var output = new String( process.getInputStream().readAllBytes(), StandardCharsets.UTF_8 );
		assertThat( process.waitFor( 60, TimeUnit.SECONDS ) ).isTrue();
		return new Result( process.exitValue(), output );
	}
}
