package org.hibernate.orm.post;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.Collectors;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import org.jboss.jandex.Indexer;

/// Checks the message id declarations of one module and records them for
/// [LoggingAggregateCheckTask].
///
/// The recorded model is written even when the module declares no logging
/// metadata, so the aggregate check can tell an empty module from a missing one.
///
/// @author Steve Ebersole
public abstract class LoggingModuleCheckTask extends DefaultTask {
	public LoggingModuleCheckTask() {
		setGroup( "verification" );
		setDescription( "Checks the message id declarations of this module" );
	}

	/// The compiled main classes of the module.
	@InputFiles
	@IgnoreEmptyDirectories
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getClassesDirs();

	/// The module name reported in diagnostics.
	@Input
	public abstract Property<String> getArtifactName();

	/// The recorded model of this module.
	@OutputFile
	public abstract RegularFileProperty getModelFile();

	@TaskAction
	public void checkLogging() throws IOException {
		final String artifactName = getArtifactName().get();
		final Indexer indexer = new Indexer();
		for ( File file : getClassesDirs().getAsFileTree().matching( (pattern) -> pattern.include( "**/*.class" ) ) ) {
			try ( InputStream stream = Files.newInputStream( file.toPath() ) ) {
				indexer.index( stream );
			}
		}

		final LoggingModel model = LoggingModelReader.read( indexer.complete(), (type) -> artifactName );
		LoggingModelFile.write( model, getModelFile().get().getAsFile() );

		final List<LoggingDiagnostic> diagnostics = new LoggingValidator().validateModule( model );
		if ( !diagnostics.isEmpty() ) {
			throw new GradleException( describe( "Message id declarations in " + artifactName, diagnostics ) );
		}
	}

	static String describe(String subject, List<LoggingDiagnostic> diagnostics) {
		return subject + " violate " + diagnostics.size() + " rule(s):\n" + diagnostics.stream()
				.map( (diagnostic) -> "  - " + diagnostic )
				.collect( Collectors.joining( "\n" ) );
	}
}
