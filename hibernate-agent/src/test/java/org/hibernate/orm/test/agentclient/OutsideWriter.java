package org.hibernate.orm.test.agentclient;

import org.hibernate.orm.test.agent.client.ClientEnhancementTests.Target;

/// Writes a persistent field directly, from a package which the Java agent was
/// told to exclude.
///
/// @author Steve Ebersole
public class OutsideWriter {
	public static void rename(Target target, String name) {
		target.name = name;
	}
}
