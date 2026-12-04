package org.hibernate.orm.test.mapping.generated;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicInsert;
import org.hibernate.annotations.Generated;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With {@link DynamicInsert @DynamicInsert}, a null {@link Generated#writable writable}
 * generated attribute is omitted from the insert, so that the database generates its
 * value, which is then read back. An assigned value is inserted as is.
 */
@JiraKey("HHH-21355")
@DomainModel(annotatedClasses = DynamicInsertWritableGeneratedTest.Thing.class)
@SessionFactory
class DynamicInsertWritableGeneratedTest {

	@Test
	void nullValueGetsDatabaseDefault(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var thing = new Thing( 1L, null );
			session.persist( thing );
			session.flush();
			assertThat( thing.status ).isEqualTo( "new" );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Thing.class, 1L ).status ).isEqualTo( "new" ) );
	}

	@Test
	void assignedValueIsInserted(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var thing = new Thing( 2L, "old" );
			session.persist( thing );
			session.flush();
			assertThat( thing.status ).isEqualTo( "old" );
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Thing.class, 2L ).status ).isEqualTo( "old" ) );
	}

	@AfterEach
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Entity(name = "DynamicWritableThing")
	@DynamicInsert
	static class Thing {
		@Id
		Long id;

		@Column(nullable = false)
		@ColumnDefault("'new'")
		@Generated(writable = true)
		String status;

		Thing() {
		}

		Thing(Long id, String status) {
			this.id = id;
			this.status = status;
		}
	}
}
