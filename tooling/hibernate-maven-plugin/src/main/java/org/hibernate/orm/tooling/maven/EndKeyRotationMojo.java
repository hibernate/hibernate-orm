package org.hibernate.orm.tooling.maven;

import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

import org.hibernate.tool.schema.Action;

/// Remove temporary schema objects after key rotation.
@Mojo(name = "end-key-rotation", requiresDependencyResolution = ResolutionScope.RUNTIME)
public class EndKeyRotationMojo extends AbstractKeyRotationMojo {
	@Override
	protected Action action() {
		return Action.END_KEY_ROTATION;
	}
}
