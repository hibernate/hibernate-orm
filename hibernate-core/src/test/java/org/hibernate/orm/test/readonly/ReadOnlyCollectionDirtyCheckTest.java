package org.hibernate.orm.test.readonly;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;
import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Jira("https://hibernate.atlassian.net/browse/HHH-21385")
@DomainModel(annotatedClasses = {
		ReadOnlyCollectionDirtyCheckTest.ListOwner.class,
		ReadOnlyCollectionDirtyCheckTest.SetOwner.class,
		ReadOnlyCollectionDirtyCheckTest.MapOwner.class,
		ReadOnlyCollectionDirtyCheckTest.JoinFetchOwner.class,
		ReadOnlyCollectionDirtyCheckTest.LateInitOwner.class
})
@SessionFactory
class ReadOnlyCollectionDirtyCheckTest {
	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void initializingReadOnlyListDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new ListOwner() ) );

		scope.inTransaction( session -> {
			session.setDefaultReadOnly( true );
			var owner = session.find( ListOwner.class, 1L );
			assertNotNull( owner );
			Hibernate.initialize( owner.dates );
			assertFalse( session.isDirty() );
		} );
	}

	@Test
	void initializingReadOnlySetDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new SetOwner() ) );

		scope.inTransaction( session -> {
			session.setDefaultReadOnly( true );
			var owner = session.find( SetOwner.class, 1L );
			assertNotNull( owner );
			Hibernate.initialize( owner.dates );
			assertFalse( session.isDirty() );
		} );
	}

	@Test
	void initializingReadOnlyMapDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new MapOwner() ) );

		scope.inTransaction( session -> {
			session.setDefaultReadOnly( true );
			var owner = session.find( MapOwner.class, 1L );
			assertNotNull( owner );
			Hibernate.initialize( owner.dates );
			assertFalse( session.isDirty() );
		} );
	}

	@Test
	void readOnlyJoinFetchDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new JoinFetchOwner();
			owner.dates.add( new Date( 0L ) );
			session.persist( owner );
		} );

		scope.inTransaction( session -> {
			var owner = session.createSelectionQuery(
							"select o from JoinFetchOwner o join fetch o.dates where o.id = :id",
							JoinFetchOwner.class
					)
					.setParameter( "id", 1L )
					.setReadOnly( true )
					.getSingleResult();
			assertNotNull( owner );
			assertTrue( session.isReadOnly( owner ) );
			assertTrue( Hibernate.isInitialized( owner.dates ) );
			assertFalse( session.isDirty() );
		} );
	}

	@Test
	void readOnlyAfterCollectionInitDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new LateInitOwner();
			owner.dates.add( new Date( 0L ) );
			session.persist( owner );
		} );

		scope.inTransaction( session -> {
			var owner = session.find( LateInitOwner.class, 1L );
			assertNotNull( owner );
			assertFalse( session.isReadOnly( owner ) );
			Hibernate.initialize( owner.dates );
			session.setReadOnly( owner, true );
			assertTrue( session.isReadOnly( owner ) );
			assertFalse( session.isDirty() );
		} );
	}

	@Entity(name = "ListOwner")
	static class ListOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		@OrderColumn(name = "list_index")
		List<Date> dates = new ArrayList<>();
	}

	@Entity(name = "SetOwner")
	static class SetOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		Set<Date> dates = new HashSet<>();
	}

	@Entity(name = "MapOwner")
	static class MapOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		Map<String, Date> dates = new HashMap<>();
	}

	@Entity(name = "JoinFetchOwner")
	static class JoinFetchOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		Set<Date> dates = new HashSet<>();
	}

	@Entity(name = "LateInitOwner")
	static class LateInitOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		Set<Date> dates = new HashSet<>();
	}
}
