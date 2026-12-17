package org.hibernate.orm.test.type.temporal.preservation;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;

import org.hibernate.cfg.MappingSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A literal rendered while the session factory is being built is checked
/// before the session factory can be asked whether temporal preservation is
/// enabled. A joined hierarchy with no discriminator column renders such
/// literals, for the loaders its persisters prepare.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
class TemporalPreservationBootLiteralTests {

	@Nested
	@DomainModel(annotatedClasses = {Shape.class, Circle.class, Square.class})
	@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "false"))
	@SessionFactory
	class Disabled {
		@Test
		void literalsAreRenderedWhileTheSessionFactoryIsBuilt(SessionFactoryScope scope) {
			verify( scope, false );
		}
	}

	@Nested
	@DomainModel(annotatedClasses = {Shape.class, Circle.class, Square.class})
	@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"))
	@SessionFactory
	class Enabled {
		@Test
		void literalsAreRenderedWhileTheSessionFactoryIsBuilt(SessionFactoryScope scope) {
			verify( scope, true );
		}
	}

	private static void verify(SessionFactoryScope scope, boolean enabled) {
		assertThat( scope.getSessionFactory().getSessionFactoryOptions().isTemporalPreservationEnabled() )
				.isEqualTo( enabled );
		assertThat( scope.getSessionFactory().getWrapperOptions().isTemporalPreservationEnabled() )
				.isEqualTo( enabled );
		scope.inTransaction( session -> {
			session.persist( new Circle( 1L ) );
			session.persist( new Square( 2L ) );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Shape.class, 1L ) ).isInstanceOf( Circle.class );
			assertThat( session.find( Shape.class, 2L ) ).isInstanceOf( Square.class );
		} );
		scope.dropData();
	}

	@Entity(name = "Shape")
	@Table(name = "tp_boot_shape")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Shape {
		@Id
		Long id;

		Shape() {
		}

		Shape(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Circle")
	@Table(name = "tp_boot_circle")
	static class Circle extends Shape {
		Circle() {
		}

		Circle(Long id) {
			super( id );
		}
	}

	@Entity(name = "Square")
	@Table(name = "tp_boot_square")
	static class Square extends Shape {
		Square() {
		}

		Square(Long id) {
			super( id );
		}
	}
}
