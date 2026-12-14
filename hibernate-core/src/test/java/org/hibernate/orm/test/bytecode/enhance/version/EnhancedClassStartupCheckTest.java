package org.hibernate.orm.test.bytecode.enhance.version;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.Version;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies that a class enhanced by the version of Hibernate in use passes
/// the enhancement version check made while a `SessionFactory` is built.
///
/// @author Steve Ebersole
@BytecodeEnhanced
@DomainModel(annotatedClasses = EnhancedClassStartupCheckTest.EnhancedEntity.class)
@SessionFactory
public class EnhancedClassStartupCheckTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21423")
	void enhancedByRunningVersionIsAccepted(SessionFactoryScope factoryScope) {
		// make sure the class really was enhanced, and stamped
		assertThat( ManagedEntity.class ).isAssignableFrom( EnhancedEntity.class );
		final var info = EnhancedEntity.class.getDeclaredAnnotation( EnhancementInfo.class );
		assertThat( info ).isNotNull();
		assertThat( info.version() ).isEqualTo( Version.getVersionString() );

		// building the SessionFactory performs the check
		assertThat( factoryScope.getSessionFactory().isOpen() ).isTrue();
	}

	@Entity(name = "EnhancedEntity")
	public static class EnhancedEntity {
		@Id
		private Integer id;
		private String name;
	}
}
