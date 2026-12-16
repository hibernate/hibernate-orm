package org.hibernate.orm.tooling.gradle;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;

/**
 * @author Steve Ebersole
 */
public abstract class TestsBase {
	protected abstract String getProjectName();
	protected abstract String getSourceSetName();
	protected abstract String getLanguageName();
	protected abstract String getCompileTaskName();

	private static GradleRunner runner(Path projectDir, String... tasks) {
		final List<String> arguments = new ArrayList<>( Arrays.asList( tasks ) );
		arguments.add( "--stacktrace" );
		arguments.add( "--no-build-cache" );
		final String mirrorInitScript = System.getProperty( "hibernate.test.mirrorInitScript" );
		if ( mirrorInitScript != null ) {
			arguments.add( "--init-script" );
			arguments.add( mirrorInitScript );
		}
		return GradleRunner.create()
				.withProjectDir( projectDir.toFile() )
				.withPluginClasspath()
				.withDebug( true )
				.withArguments( arguments )
				.forwardOutput();
	}

	public void testEnhancement(Path projectDir) throws Exception {
		final String buildFilePath = getProjectName() + "/build.gradle";
		final String sourceSetName = getSourceSetName();
		final String compileTaskName = getCompileTaskName();

		final File classesDir = new File( projectDir.toFile(), "build/classes/" + getLanguageName() + "/" + sourceSetName );

		Copier.copyProject( buildFilePath, projectDir );

		System.out.println( "Starting execution ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~" );
		final GradleRunner gradleRunner = runner( projectDir, "clean", compileTaskName );

		final BuildResult result = gradleRunner.build();
		final BuildTask task = result.task( ":" + compileTaskName );
		assertThat( task ).isNotNull();
		assertThat( task.getOutcome() ).isEqualTo( TaskOutcome.SUCCESS );

		// make sure the class is enhanced
		final ClassLoader classLoader = Helper.toClassLoader( classesDir );
		TestHelper.verifyEnhanced( classLoader, "TheEmbeddable" );
		TestHelper.verifyEnhanced( classLoader, "TheEntity" );
	}

	@Test
	public void testEnhancementUpToDate(Path projectDir) throws Exception {
		final String buildFilePath = getProjectName() + "/build.gradle";
		final String sourceSetName = getSourceSetName();
		final String compileTaskName = getCompileTaskName();

		final File classesDir = new File( projectDir.toFile(), "build/classes/" + getLanguageName() + "/" + sourceSetName );

		Copier.copyProject( buildFilePath, projectDir );

		{
			System.out.println( "Starting first execution ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~" );
			final GradleRunner gradleRunner = runner( projectDir, "clean", compileTaskName );

			final BuildResult result = gradleRunner.build();
			final BuildTask task = result.task( ":" + compileTaskName );
			assertThat( task ).isNotNull();
			assertThat( task.getOutcome() ).isEqualTo( TaskOutcome.SUCCESS );

			// make sure the class is enhanced
			final ClassLoader classLoader = Helper.toClassLoader( classesDir );
			TestHelper.verifyEnhanced( classLoader, "TheEntity" );
		}

		{
			System.out.println( "Starting second execution ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~" );
			final GradleRunner gradleRunner = runner( projectDir, compileTaskName );
			final BuildResult result = gradleRunner.build();
			final BuildTask task = result.task( ":" + compileTaskName );
			assertThat( task ).isNotNull();
			assertThat( task.getOutcome() ).isEqualTo( TaskOutcome.UP_TO_DATE );

			// and again
			final ClassLoader classLoader = Helper.toClassLoader( classesDir );
			TestHelper.verifyEnhanced( classLoader, "TheEntity" );
		}
	}

}
