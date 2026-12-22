package org.hibernate.orm.post;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import org.hibernate.orm.post.LoggingModel.Declaration;

/// Checks the message id declarations of all modules together, using the
/// models recorded by each module's [LoggingModuleCheckTask].
///
/// @author Steve Ebersole
public abstract class LoggingAggregateCheckTask extends DefaultTask {
	public LoggingAggregateCheckTask() {
		setGroup( "verification" );
		setDescription( "Checks message id blocks, ranges and ids across all modules" );
	}

	/// The recorded model of each contributing module.
	@InputFiles
	@PathSensitive(PathSensitivity.NONE)
	public abstract ConfigurableFileCollection getModuleModels();

	/// The modules expected to contribute a model.
	@Input
	public abstract SetProperty<String> getExpectedModules();

	/// The combined model, for the logging report.
	@OutputFile
	public abstract RegularFileProperty getModelFile();

	@TaskAction
	public void checkLogging() throws IOException {
		final List<Declaration> declarations = new ArrayList<>();
		final TreeSet<String> contributing = new TreeSet<>();
		for ( File file : new TreeSet<>( getModuleModels().getFiles() ) ) {
			final LoggingModel model = LoggingModelFile.read( file );
			declarations.addAll( model.getDeclarations() );
			for ( Declaration declaration : model.getDeclarations() ) {
				contributing.add( declaration.getArtifact() );
			}
		}

		final LoggingModel model = new LoggingModel( declarations );
		final List<LoggingDiagnostic> diagnostics = new ArrayList<>( new LoggingValidator().validateAggregate( model ) );

		final int expected = getExpectedModules().get().size();
		final int received = getModuleModels().getFiles().size();
		if ( received != expected ) {
			diagnostics.add( new LoggingDiagnostic(
					LoggingDiagnostic.Cause.MISSING_MODULE,
					getPath(),
					"Expected the models of " + expected + " modules " + new TreeSet<>( getExpectedModules().get() )
							+ " but received " + received
			) );
		}
		for ( String module : contributing ) {
			if ( !getExpectedModules().get().contains( module ) ) {
				diagnostics.add( new LoggingDiagnostic(
						LoggingDiagnostic.Cause.MISSING_MODULE,
						module,
						"Declares logging metadata but is not among the expected modules"
				) );
			}
		}

		LoggingModelFile.write( model, getModelFile().get().getAsFile() );
		if ( !diagnostics.isEmpty() ) {
			throw new GradleException(
					LoggingModuleCheckTask.describe( "Message id declarations across modules", diagnostics )
			);
		}
		getLogger().info(
				"Checked {} logging declarations from {} modules",
				declarations.size(),
				contributing.size()
		);
	}
}
