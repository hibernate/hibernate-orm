package org.hibernate.orm.test.id;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@JiraKey("HHH-14222")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = { FixedWidthCollectionOwnerTest.Owner.class, FixedWidthCollectionOwnerTest.Child.class })
@SessionFactory
public class FixedWidthCollectionOwnerTest {

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = "a";
			final var child = new Child();
			child.id = "b";
			owner.children.add( child );
			session.persist( owner );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void databasePadsFixedWidthForeignKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String ownerId = session.createNativeQuery( "select owner_id from fixed_owner", String.class )
					.getSingleResult();
			final String foreignKey = session.createNativeQuery( "select owner_fk from fixed_child", String.class )
					.getSingleResult();
			assertEquals( "a         ", ownerId );
			assertEquals( ownerId, foreignKey );
		} );
	}

	@Test
	void unpaddedIdentifierLoadsCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, "a" );
			assertNotNull( owner );
			assertEquals( 1, owner.children.size() );
		} );
	}

	@Test
	void paddedIdentifierLoadsCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, "a         " );
			assertNotNull( owner );
			assertEquals( 1, owner.children.size() );
		} );
	}

	@Test
	void queryLoadedIdentifierLoadsCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = session.createSelectionQuery( "from FixedOwner", Owner.class ).getSingleResult();
			assertEquals( 1, owner.children.size() );
		} );
	}

	@Entity(name = "FixedOwner")
	@Table(name = "fixed_owner")
	static class Owner {
		@Id
		@Column(name = "owner_id", columnDefinition = "char(10)")
		String id;

		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "owner_fk", columnDefinition = "char(10)")
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "FixedChild")
	@Table(name = "fixed_child")
	static class Child {
		@Id
		@Column(name = "child_id", columnDefinition = "char(10)")
		String id;
	}
}
