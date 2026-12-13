package org.hibernate.tool.hbm2ddl;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import org.apache.tools.ant.BuildException;
import org.apache.tools.ant.Task;
import org.apache.tools.ant.types.Path;

import org.hibernate.tool.schema.Action;

/// Begin, execute, or end a key rotation against the application's database.
public class KeyRotationTask extends Task {
	private Action action;
	private String persistenceUnit;
	private List<String> managedClasses = List.of();
	private File propertiesFile;
	private String tenant;
	private Path classpath;

	public void setAction(String action) {
		this.action = Action.interpretHbm2ddlSetting( action );
	}

	public void setPersistenceUnit(String persistenceUnit) {
		this.persistenceUnit = persistenceUnit;
	}

	public void setManagedClasses(String classes) {
		managedClasses = Arrays.stream( classes.split( "," ) ).map( String::trim ).toList();
	}

	public void setPropertiesFile(File propertiesFile) {
		this.propertiesFile = propertiesFile;
	}

	public void setTenant(String tenant) {
		this.tenant = tenant;
	}

	public Path createClasspath() {
		if ( classpath == null ) {
			classpath = new Path( getProject() );
		}
		return classpath.createPath();
	}

	@Override
	public void execute() {
		try {
			KeyRotation.execute(
					action,
					persistenceUnit,
					managedClasses,
					propertiesFile,
					tenant,
					classpath == null ? List.of() : Arrays.stream( classpath.list() ).map( File::new ).toList()
			);
		}
		catch (IOException | RuntimeException e) {
			throw new BuildException( "Could not execute key rotation action", e, getLocation() );
		}
	}
}
