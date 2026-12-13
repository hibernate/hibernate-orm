package org.hibernate.orm.tooling.maven;

import java.io.File;
import java.io.IOException;
import java.util.List;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Parameter;

import org.hibernate.tool.hbm2ddl.KeyRotation;
import org.hibernate.tool.schema.Action;

/// Shared inputs for key rotation actions.
public abstract class AbstractKeyRotationMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project.runtimeClasspathElements}", readonly = true, required = true)
	private List<String> classpath;

	/// Name of a persistence unit in META-INF/persistence.xml.
	@Parameter(property = "hibernate.persistenceUnit")
	private String persistenceUnit;

	/// Fully qualified class names, as an alternative to a persistence unit.
	@Parameter
	private List<String> managedClasses;

	/// File containing Hibernate connection and key settings.
	@Parameter(property = "hibernate.propertiesFile")
	private File propertiesFile;

	/// Restrict the operation to one tenant.
	@Parameter(property = "hibernate.tenant")
	private String tenant;

	protected abstract Action action();

	@Override
	public void execute() throws MojoExecutionException {
		try {
			KeyRotation.execute(
					action(),
					persistenceUnit,
					managedClasses == null ? List.of() : managedClasses,
					propertiesFile,
					tenant,
					classpath.stream().map( File::new ).toList()
			);
		}
		catch (IOException | RuntimeException e) {
			throw new MojoExecutionException( "Could not execute " + action().getExternalHbm2ddlName(), e );
		}
	}
}
