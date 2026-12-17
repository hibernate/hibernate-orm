package org.hibernate.orm;

import java.util.Collections;

import org.gradle.api.Project;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * Transports a local path without making its location or contents a task input.
 * Callers must declare the underlying data inputs separately.
 *
 * @author Steve Ebersole
 */
public class FileCommandLineArgumentProvider implements CommandLineArgumentProvider {
	private final String argumentName;
	private final Property<FileSystemLocation> path;

	public FileCommandLineArgumentProvider(String argumentName, Project project) {
		this.argumentName = argumentName;
		path = project.getObjects().property( FileSystemLocation.class );
	}

	public FileCommandLineArgumentProvider(String argumentName, RegularFile path, Project project) {
		this( argumentName, (FileSystemLocation) path, project );
	}

	public FileCommandLineArgumentProvider(String argumentName, FileSystemLocation path, Project project) {
		this( argumentName, project );
		this.path.set( path );
	}

	@Input
	public String getArgumentName() {
		return argumentName;
	}

	@Internal
	public Property<FileSystemLocation> getPath() {
		return path;
	}

	@Override
	public Iterable<String> asArguments() {
		return Collections.singleton( "-D" + argumentName + "=" + path.get().getAsFile().getAbsolutePath() );
	}
}
