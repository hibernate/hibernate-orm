package org.hibernate.temporal.audit.collection;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.annotations.SQLOrder;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@AuditedTest
@DomainModel(annotatedClasses = { AuditIdBagTest.Owner.class, DefaultChangelog.class })
@SessionFactory
class AuditIdBagTest {
	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new Owner();
			owner.id = 1;
			owner.tags.addAll( List.of( "a", "a", "b" ) );
			session.persist( owner );
		} );
		scope.inTransaction( session -> session.find( Owner.class, 1 ).tags.add( "a" ) );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void removeEqualElements(SessionFactoryScope scope) {
		// The bag is ordered by tag_id so remove("a") removes the lowest remaining id.
		var firstTwo = scope.fromSession( session -> session.createNativeQuery(
				"select tag_id from owner_tags where tag = 'a' order by tag_id",
				Long.class
		).setMaxResults( 2 ).getResultList() );
		scope.inTransaction( session -> session.find( Owner.class, 1 ).tags.remove( "a" ) );
		var changeset = scope.fromTransaction( session -> {
			session.find( Owner.class, 1 ).tags.remove( "a" );
			return session.getCurrentChangesetIdentifier();
		} );

		var deleted = scope.fromSession( session -> session.createNativeQuery(
				"select tag_id from owner_tags_AUD where REVTYPE = 2 order by REV",
				Long.class
		).getResultList() );
		assertThat( deleted ).containsExactlyElementsOf( firstTwo );
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession() ) {
			assertThat( session.find( Owner.class, 1 ).tags ).containsExactlyInAnyOrder( "a", "b" );
		}
	}

	@Audited
	@Entity(name = "Owner")
	@SequenceGenerator(name = "tag_ids", sequenceName = "tag_ids")
	static class Owner {
		@Id
		int id;
		@ElementCollection
		@CollectionTable(name = "owner_tags")
		@Column(name = "tag")
		@CollectionId(column = @Column(name = "tag_id"), generator = "tag_ids")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		@SQLOrder("tag_id")
		List<String> tags = new ArrayList<>();
	}
}
