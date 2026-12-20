package org.hibernate.orm.test.mapping.naturalid;

import org.hibernate.Hibernate;
import org.hibernate.annotations.NaturalId;
import org.hibernate.pretty.MessageHelper;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		NaturalIdTraceLoggingTest.School.class,
		NaturalIdTraceLoggingTest.SchoolRecord.class,
		NaturalIdTraceLoggingTest.Student.class,
		NaturalIdTraceLoggingTest.ArrayRecord.class
})
@SessionFactory
@Jira("HHH-20448")
class NaturalIdTraceLoggingTest {
	@Test
	void rendersScalarNaturalId(SessionFactoryScope scope) {
		assertThat( render( scope, School.class, "basic-code" ) ).contains( "basic-code" );
		assertThat( render( scope, School.class, null ) ).isEqualTo( "null" );
	}

	@Test
	void rendersArrayAsScalarNaturalId(SessionFactoryScope scope) {
		assertThat( render( scope, ArrayRecord.class, new String[] { "alpha", "beta" } ) )
				.contains( "alpha", "beta" );
		assertThat( render( scope, ArrayRecord.class, new String[] { "alpha" } ) ).contains( "alpha" );
	}

	@Test
	void rendersCompoundNaturalIdWithNullAssociation(SessionFactoryScope scope) {
		final var descriptor = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Student.class );
		final var values = descriptor.getNaturalIdMapping()
				.extractNaturalIdFromEntity( new Student( "nullable", null ) );
		assertThat( render( scope, Student.class, values ) ).contains( "nullable", "null" );
	}

	@Test
	void rendersAssociationWithoutInitializingProxy(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var schoolName = factory.getMappingMetamodel().getEntityDescriptor( School.class ).getEntityName();
		scope.inTransaction( session -> {
			final var school = session.getReference( School.class, 1 );
			assertThat( Hibernate.isInitialized( school ) ).isFalse();
			assertThat( render( scope, SchoolRecord.class, school ) ).isEqualTo( schoolName + "#1" );
			assertThat( Hibernate.isInitialized( school ) ).isFalse();
		} );
	}

	private static String render(SessionFactoryScope scope, Class<?> entityType, Object naturalId) {
		final var factory = scope.getSessionFactory();
		return MessageHelper.naturalIdToLoggableString(
				naturalId,
				factory.getMappingMetamodel().getEntityDescriptor( entityType ),
				factory
		);
	}

	@Entity(name = "School")
	static class School {
		@Id
		private Integer identifier;
		@NaturalId
		private String name;

		@Override
		public String toString() {
			throw new AssertionError( "Rendering a natural ID invoked School.toString()" );
		}
	}

	@Entity(name = "SchoolRecord")
	static class SchoolRecord {
		@Id
		private Integer identifier;
		@ManyToOne
		@NaturalId
		private School school;
	}

	@Entity(name = "Student")
	static class Student {
		@Id
		private Integer identifier;
		@NaturalId
		private String name;
		@ManyToOne
		@NaturalId
		private School school;

		Student() {
		}

		Student(String name, School school) {
			this.name = name;
			this.school = school;
		}
	}

	@Entity(name = "ArrayRecord")
	static class ArrayRecord {
		@Id
		private Integer identifier;
		@NaturalId
		private String[] labels;
	}
}
