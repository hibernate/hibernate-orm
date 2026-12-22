package org.hibernate.orm.post;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

/// Assembles the logging reference.  The tracked documents are copied beside
/// the fragments generated from the model which the aggregate check validated,
/// so their includes resolve relative to the assembled document.
///
/// @see LoggingReference
/// @see LoggingAggregateCheckTask
///
/// @author Steve Ebersole
public abstract class LoggingReportTask extends DefaultTask {
	/// Directory of the generated fragments within the assembled reference.
	public static final String GENERATED_DIR = "generated";

	public LoggingReportTask() {
		setGroup( "hibernate-reports" );
		setDescription( "Assembles the logging reference from the validated logging model and the tracked investigations" );
	}

	/// The combined model written by the aggregate check.
	@InputFile
	@PathSensitive(PathSensitivity.NONE)
	public abstract RegularFileProperty getModelFile();

	/// The tracked documents - the introduction and the investigations.
	@InputDirectory
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract DirectoryProperty getProseDirectory();

	/// The assembled reference.
	@OutputDirectory
	public abstract DirectoryProperty getReferenceDirectory();

	/// The allocation table, for contributors.
	@OutputFile
	public abstract RegularFileProperty getAllocationFile();

	@TaskAction
	public void generateLoggingReport() throws IOException {
		final LoggingModel model = LoggingModelFile.read( getModelFile().get().getAsFile() );

		final Map<String, String> prose = new TreeMap<>();
		final File[] proseFiles = getProseDirectory().get().getAsFile().listFiles( (dir, name) -> name.endsWith( ".adoc" ) );
		if ( proseFiles != null ) {
			for ( File file : proseFiles ) {
				prose.put( file.getName(), Files.readString( file.toPath(), StandardCharsets.UTF_8 ) );
			}
		}

		final LoggingReference reference = new LoggingReference( model, prose );
		if ( !reference.getDiagnostics().isEmpty() ) {
			throw new GradleException(
					LoggingModuleCheckTask.describe( "Logging reference anchors and links", reference.getDiagnostics() )
			);
		}

		final File directory = getReferenceDirectory().get().getAsFile();
		getProject().delete( directory );
		final File generated = new File( directory, GENERATED_DIR );
		Files.createDirectories( generated.toPath() );
		for ( Map.Entry<String, String> entry : prose.entrySet() ) {
			write( new File( directory, entry.getKey() ), entry.getValue() );
		}
		write( new File( generated, "category-index.adoc" ), reference.renderIndex() );
		write( new File( generated, "categories.adoc" ), reference.renderEntries() );

		final File allocation = getAllocationFile().get().getAsFile();
		Files.createDirectories( allocation.getParentFile().toPath() );
		write( allocation, reference.renderAllocation() );
	}

	private static void write(File file, String content) throws IOException {
		Files.writeString( file.toPath(), content, StandardCharsets.UTF_8 );
	}
}
