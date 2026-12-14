package org.hibernate.orm.test.flush;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.FlushMode;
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

/**
 * A query which runs while the session is flushing, here from a getter which the flush reads,
 * must not clear the state of the flush in progress.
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
	void collectionChangeIsFlushed(FlushMode flushMode, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setHibernateFlushMode( flushMode );
			Document document = session.find( Document.class, 1L );
			document.getTags().add( "b" );
			querySession = session;
			session.flush();
			querySession = null;
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Document.class, 1L ).getTags() ).containsExactlyInAnyOrder( "a", "b" ) );
	}

	@Test
	void collectionChangeIsFlushedOnCommit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setHibernateFlushMode( FlushMode.COMMIT );
			Document document = session.find( Document.class, 1L );
			document.getTags().add( "b" );
			querySession = session;
		} );
		querySession = null;
		scope.inTransaction( session ->
				assertThat( session.find( Document.class, 1L ).getTags() ).containsExactlyInAnyOrder( "a", "b" ) );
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
