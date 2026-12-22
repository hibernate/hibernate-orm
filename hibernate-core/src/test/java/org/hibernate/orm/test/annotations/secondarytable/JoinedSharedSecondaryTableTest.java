package org.hibernate.orm.test.annotations.secondarytable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.SecondaryTable;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		JoinedSharedSecondaryTableTest.Parent.class,
		JoinedSharedSecondaryTableTest.Child.class
})
@SessionFactory
class JoinedSharedSecondaryTableTest {
	@Entity(name = "JoinedParent")
	@Inheritance(strategy = InheritanceType.JOINED)
	@SecondaryTable(name = "JoinedDetails")
	static class Parent {
		@Id
		long id;
		@Column(table = "JoinedDetails")
		String parentName;
	}

	@Entity(name = "JoinedChild")
	@SecondaryTable(name = "JoinedDetails")
	static class Child extends Parent {
		@Column(table = "JoinedDetails")
		String childName;
	}

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var child = new Child();
			child.id = 1L;
			child.parentName = "parent";
			child.childName = "child";
			session.persist( child );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void updateParent(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1, session
				.createMutationQuery( "update JoinedParent set parentName = 'changed'" )
				.executeUpdate() ) );
		scope.inSession( session -> {
			final var child = session.find( Child.class, 1L );
			assertEquals( "changed", child.parentName );
			assertEquals( "child", child.childName );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	void updateChild(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1, session
				.createMutationQuery( "update JoinedChild set childName = 'changed'" )
				.executeUpdate() ) );
		scope.inSession( session -> {
			final var child = session.find( Child.class, 1L );
			assertEquals( "parent", child.parentName );
			assertEquals( "changed", child.childName );
		} );
	}
}
