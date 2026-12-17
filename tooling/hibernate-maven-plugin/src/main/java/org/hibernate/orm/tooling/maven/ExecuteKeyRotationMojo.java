package org.hibernate.orm.tooling.maven;

import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

import org.hibernate.tool.schema.Action;

/// Rotate encryption keys and recompute blind indexes.
@Mojo(name = "execute-key-rotation", requiresDependencyResolution = ResolutionScope.RUNTIME)
public class ExecuteKeyRotationMojo extends AbstractKeyRotationMojo {
	@Override
	protected Action action() {
		return Action.EXECUTE_KEY_ROTATION;
	}
}
