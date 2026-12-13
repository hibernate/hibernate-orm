package org.hibernate.orm.tooling.gradle;

import java.io.IOException;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.api.tasks.options.Option;

import org.hibernate.tool.hbm2ddl.KeyRotation;
import org.hibernate.tool.schema.Action;

/// Run schema management using the compiled application and its JDBC driver.
@UntrackedTask(because = "Key rotations modify an external database")
public abstract class KeyRotationTask extends DefaultTask {
	@Input
	public abstract Property<Action> getSchemaAction();

	@Classpath
	public abstract ConfigurableFileCollection getClasspath();

	@Input
	@Optional
	public abstract Property<String> getPersistenceUnit();

	@Input
	public abstract ListProperty<String> getManagedClasses();

	@InputFile
	@PathSensitive(PathSensitivity.NONE)
	@Optional
	public abstract RegularFileProperty getPropertiesFile();

	@Input
	@Optional
	@Option(option = "tenant", description = "The tenant identifier")
	public abstract Property<String> getTenant();

	@TaskAction
	public void executeRotation() throws IOException {
		KeyRotation.execute(
				getSchemaAction().get(),
				getPersistenceUnit().getOrNull(),
				getManagedClasses().get(),
				getPropertiesFile().getAsFile().getOrNull(),
				getTenant().getOrNull(),
				getClasspath()
		);
	}
}
