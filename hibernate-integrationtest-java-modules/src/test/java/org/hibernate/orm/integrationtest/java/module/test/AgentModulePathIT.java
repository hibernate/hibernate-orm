package org.hibernate.orm.integrationtest.java.module.test;

import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.orm.integrationtest.java.module.test.entity.Author;
import org.hibernate.orm.integrationtest.java.module.test.service.AuthorService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests the Hibernate Java agent with an application on the module path.
/// Runs only in a JVM started with the agent.
///
/// @author Steve Ebersole
public class AgentModulePathIT {

	@Test
	public void entityOfNamedModuleIsEnhanced() {
		assertTrue( Author.class.getModule().isNamed(), "The entity must be in a named module" );
		assertTrue( SelfDirtinessTracker.class.getModule().isNamed(), "Hibernate must be in a named module" );
		assertTrue(
				SelfDirtinessTracker.class.isAssignableFrom( Author.class ),
				"The entity must have been enhanced by the agent"
		);

		final var service = new AuthorService();
		service.add( "agent", 7 );
		service.update( "agent", 8 );
		assertEquals( (Integer) 8, service.getFavoriteNumber( "agent" ) );
	}
}
