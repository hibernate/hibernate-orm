package org.hibernate.orm.tooling.maven;

import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

import org.hibernate.tool.schema.Action;

/// Prepare the schema for key rotation without requiring the encryption keys.
@Mojo(name = "begin-key-rotation", requiresDependencyResolution = ResolutionScope.RUNTIME)
public class BeginKeyRotationMojo extends AbstractKeyRotationMojo {
	@Override
	protected Action action() {
		return Action.BEGIN_KEY_ROTATION;
	}
}
