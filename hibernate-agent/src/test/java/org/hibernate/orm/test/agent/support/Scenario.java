package org.hibernate.orm.test.agent.support;

import org.hibernate.SessionFactory;

/// Work done against a model by a class defined in the same class loader as
/// the model. This interface itself is shared with the test.
///
/// @author Steve Ebersole
public interface Scenario {
	/// @return a description of what was observed, for the test to assert on
	String run(SessionFactory factory);
}
