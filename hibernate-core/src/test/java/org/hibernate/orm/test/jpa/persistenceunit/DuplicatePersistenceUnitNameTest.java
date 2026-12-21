package org.hibernate.orm.test.jpa.persistenceunit;

import java.util.List;

import org.hibernate.jpa.boot.spi.PersistenceXmlParser;

import org.hibernate.jpa.internal.PersistenceUnitLogging;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.LoggingInspections;
import org.hibernate.testing.orm.junit.LoggingInspectionsScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Andrea Boriero
 */
@JiraKey(value = "HHH-11845")
@LoggingInspections(
		messages = {
				@LoggingInspections.Message(
						messageKey = "ORM214202",
						loggers = @org.hibernate.testing.orm.junit.Logger(loggerName = PersistenceUnitLogging.NAME)
				)
		}
)
public class DuplicatePersistenceUnitNameTest {

	@Test
	public void testDuplicatePersistenceUnitNameLogAWarnMessage(LoggingInspectionsScope scope) {
		PersistenceXmlParser.create().parse( List.of(
				DuplicatePersistenceUnitNameTest.class.getResource( "/org/hibernate/jpa/test/persistenceunit/META-INF/persistence.xml" ),
				DuplicatePersistenceUnitNameTest.class.getResource( "/org/hibernate/jpa/test/persistenceunit/META-INF/persistenceUnitForNameDuplicationTest.xml" )
		) );
		assertTrue( scope.getWatcher( "ORM214202", PersistenceUnitLogging.NAME ).wasTriggered(),
				"The warning ORM214202 was not logged" );
	}
}
