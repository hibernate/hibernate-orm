package org.hibernate.orm.test.flush;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * A query must not run while the session is flushing, here from a getter which the flush reads.
 * It used to clear the state of the flush in progress, and the flush then failed with a
 * {@code NullPointerException}. Now the query fails with a clear message.
 */
@JiraKey("HHH-21329")
@DomainModel(annotatedClasses = QueryDuringFlushTest.Document.class)
@SessionFactory
public class QueryDuringFlushTest {

	private static Session querySession;

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Document document = new Document();
			document.setId( 1L );
			document.setName( "doc" );
			document.getTags().add( "a" );
			session.persist( document );
		} );
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		querySession = null;
		scope.dropData();
	}

	@ParameterizedTest
	@EnumSource(value = FlushMode.class, names = {"COMMIT", "MANUAL"})
	void queryDuringFlushFails(FlushMode flushMode, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setHibernateFlushMode( flushMode );
			Document document = session.find( Document.class, 1L );
			document.getTags().add( "b" );
			querySession = session;
			try {
				assertThatThrownBy( session::flush )
						.isInstanceOf( HibernateException.class )
						.hasMessageStartingWith( UNSAFE_USE );
			}
			finally {
				querySession = null;
			}
			session.getTransaction().markRollbackOnly();
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Document.class, 1L ).getTags() ).containsExactly( "a" ) );
	}

	@Test
	void queryDuringFlushOnCommitFails(SessionFactoryScope scope) {
		Throwable thrown = catchThrowable( () -> scope.inTransaction( session -> {
			session.setHibernateFlushMode( FlushMode.COMMIT );
			Document document = session.find( Document.class, 1L );
			document.getTags().add( "b" );
			querySession = session;
		} ) );
		querySession = null;
		assertThat( causes( thrown ) )
				.anySatisfy( cause -> assertThat( cause )
						.isInstanceOf( HibernateException.class )
						.hasMessageStartingWith( UNSAFE_USE ) );
		scope.inTransaction( session ->
				assertThat( session.find( Document.class, 1L ).getTags() ).containsExactly( "a" ) );
	}

	private static final String UNSAFE_USE =
			"Unsafe use of the session: a query was executed while the session was being flushed";

	private static List<Throwable> causes(Throwable thrown) {
		List<Throwable> causes = new ArrayList<>();
		for ( Throwable t = thrown; t != null && !causes.contains( t ); t = t.getCause() ) {
			causes.add( t );
		}
		return causes;
	}

	@Entity(name = "Document")
	@Table(name = "query_during_flush_doc")
	@Access(AccessType.PROPERTY)
	public static class Document {
		private Long id;
		private String name;
		private Set<String> tags = new HashSet<>();

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			if ( querySession != null ) {
				// a getter which reads the database, which the flush calls
				querySession.createSelectionQuery( "select count(*) from Document", Long.class ).getSingleResult();
			}
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		@ElementCollection
		public Set<String> getTags() {
			return tags;
		}

		public void setTags(Set<String> tags) {
			this.tags = tags;
		}
	}
}
