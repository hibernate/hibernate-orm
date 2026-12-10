package org.hibernate.orm.test.orphan.one2one;

import java.util.Locale;
import java.util.UUID;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;

import static jakarta.persistence.CascadeType.ALL;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		OneToOneOrphanReplacementFetchTest.Parent.class,
		OneToOneOrphanReplacementFetchTest.Child.class
})
@SessionFactory(useCollectingStatementObserver = true)
class OneToOneOrphanReplacementFetchTest {
	private static final UUID PARENT_ID = new UUID( 0, 1 );
	private static final UUID ORIGINAL_CHILD_ID = new UUID( 0, 10 );
	private static final UUID REPLACEMENT_CHILD_ID = new UUID( 0, 20 );

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = PARENT_ID;
			parent.child = new Child();
			parent.child.id = ORIGINAL_CHILD_ID;
			parent.child.parent = parent;
			session.persist( parent );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest(name = "explicitPersist = {0}")
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-19049")
	void testFetchAfterReplacingOrphan(boolean explicitPersist, SessionFactoryScope scope) {
		var statementObserver = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			var parent = session.createSelectionQuery(
					"from Parent p join fetch p.child where p.id = :id",
					Parent.class
			).setParameter( "id", PARENT_ID ).getSingleResult();
			var previous = parent.child;
			statementObserver.clear();

			var replacement = new Child();
			replacement.id = REPLACEMENT_CHILD_ID;
			replacement.parent = parent;
			parent.child = replacement;
			if ( explicitPersist ) {
				session.persist( replacement );
			}
			session.flush();

			// Fetch again in the same persistence context without clearing or refreshing.
			var fetched = session.createSelectionQuery(
					"from Parent p join fetch p.child where p.id = :id",
					Parent.class
			).setParameter( "id", PARENT_ID ).getSingleResult();
			assertThat( fetched ).isSameAs( parent );
			assertThat( fetched.child ).isSameAs( replacement );
			assertThat( session.contains( previous ) ).isFalse();
		} );

		// Include the commit flush, which must not delete the orphan a second time.
		assertThat( statementObserver.getSqlQueries() )
				.filteredOn( sql -> sql.toLowerCase( Locale.ROOT ).startsWith( "delete " ) )
				.hasSize( 1 );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select c.id from Child c", UUID.class ).getResultList() )
					.containsExactly( REPLACEMENT_CHILD_ID );
			assertThat( session.find( Parent.class, PARENT_ID ).child.id ).isEqualTo( REPLACEMENT_CHILD_ID );
		} );
	}

	@Entity(name = "Parent")
	static class Parent {
		@Id
		UUID id;

		@OneToOne(mappedBy = "parent", cascade = ALL, orphanRemoval = true)
		Child child;
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		UUID id;

		@OneToOne
		@JoinColumn(name = "parent_id")
		Parent parent;
	}
}
