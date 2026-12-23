package org.hibernate.community.dialect;

import org.hibernate.Length;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;

import static org.assertj.core.api.Assertions.assertThat;

@RequiresDialect(CUBRIDDialect.class)
@DomainModel(annotatedClasses = CUBRIDBinaryInListTest.Document.class)
@SessionFactory
class CUBRIDBinaryInListTest {

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Document( 1, new byte[] { 1 } ) );
			session.persist( new Document( 2, new byte[] { 2 } ) );
			session.persist( new Document( 3, new byte[] { 3 } ) );
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	void lobInList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var ids = session.createSelectionQuery(
					"select d.id from Document d where d.lob in (:first, :second) order by d.id",
					Integer.class
			).setParameter( "first", new byte[] { 1 } ).setParameter( "second", new byte[] { 3 } ).getResultList();
			assertThat( ids ).containsExactly( 1, 3 );
			final var otherIds = session.createSelectionQuery(
					"select d.id from Document d where d.lob not in (:first, :second) order by d.id",
					Integer.class
			).setParameter( "first", new byte[] { 1 } ).setParameter( "second", new byte[] { 3 } ).getResultList();
			assertThat( otherIds ).containsExactly( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	void longBinaryInList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var ids = session.createSelectionQuery(
					"select d.id from Document d where d.longBinary in (:first, :second) order by d.id",
					Integer.class
			).setParameter( "first", new byte[] { 1 } ).setParameter( "second", new byte[] { 3 } ).getResultList();
			assertThat( ids ).containsExactly( 1, 3 );
			final var otherIds = session.createSelectionQuery(
					"select d.id from Document d where d.longBinary not in (:first, :second) order by d.id",
					Integer.class
			).setParameter( "first", new byte[] { 1 } ).setParameter( "second", new byte[] { 3 } ).getResultList();
			assertThat( otherIds ).containsExactly( 2 );
		} );
	}

	@Entity(name = "Document")
	static class Document {
		@Id
		Integer id;

		@Lob
		byte[] lob;

		@Column(length = Length.LONG32)
		byte[] longBinary;

		Document() {
		}

		Document(Integer id, byte[] content) {
			this.id = id;
			this.lob = content;
			this.longBinary = content;
		}
	}
}
