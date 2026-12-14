package org.hibernate.orm.test.flush;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.FlushMode;
import org.hibernate.HibernateException;
import org.hibernate.Session;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Like {@link QueryDuringFlushTest}, but the query runs only once, from a getter which the
 * persist cascade at the start of the flush reads, before the entities are flushed.
 */
@JiraKey("HHH-21329")
@DomainModel(annotatedClasses = {
		QueryDuringCascadeOnFlushTest.Parent.class,
		QueryDuringCascadeOnFlushTest.Kid.class
})
@SessionFactory
public class QueryDuringCascadeOnFlushTest {

	private static Session querySession;

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Parent parent = new Parent();
			parent.setId( 1L );
			parent.getTags().add( "a" );
			session.persist( parent );
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		querySession = null;
		scope.dropData();
	}

	@Test
	void queryFromCascadedGetterFails(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setHibernateFlushMode( FlushMode.COMMIT );
			Parent parent = session.find( Parent.class, 1L );
			parent.getTags().add( "b" );
			querySession = session;
			// the cascade wraps what the getter throws in a PropertyAccessException
			assertThatThrownBy( session::flush )
					.isInstanceOf( HibernateException.class )
					.rootCause()
					.isInstanceOf( HibernateException.class )
					.hasMessageStartingWith(
							"Unsafe use of the session: a query was executed while the session was being flushed" );
			session.getTransaction().markRollbackOnly();
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Parent.class, 1L ).getTags() ).containsExactly( "a" ) );
	}

	@Entity(name = "Parent")
	@Table(name = "query_during_cascade_parent")
	@Access(AccessType.PROPERTY)
	public static class Parent {
		private Long id;
		private Set<String> tags = new HashSet<>();
		private List<Kid> kids = new ArrayList<>();

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@ElementCollection
		public Set<String> getTags() {
			return tags;
		}

		public void setTags(Set<String> tags) {
			this.tags = tags;
		}

		@OneToMany(cascade = CascadeType.PERSIST)
		public List<Kid> getKids() {
			if ( querySession != null ) {
				// only the first call queries, and the persist cascade makes it
				Session session = querySession;
				querySession = null;
				session.createSelectionQuery( "select count(*) from Kid", Long.class ).getSingleResult();
			}
			return kids;
		}

		public void setKids(List<Kid> kids) {
			this.kids = kids;
		}
	}

	@Entity(name = "Kid")
	@Table(name = "query_during_cascade_kid")
	public static class Kid {
		@Id
		Long id;
	}
}
