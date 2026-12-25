/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.temporal.audit;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Tuple;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@JiraKey("HHH-21543")
@DomainModel(annotatedClasses = {
		CompositeForeignKeyProjectionTest.Clerk.class,
		CompositeForeignKeyProjectionTest.Desk.class
})
@SessionFactory
class CompositeForeignKeyProjectionTest {
	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void owningCompositeForeignKeyProjection(SessionFactoryScope scope) {
		final var key = new ClerkKey( 11, 12 );
		scope.inTransaction( session -> {
			final var clerk = new Clerk();
			clerk.id = key;
			session.persist( clerk );
			final var assigned = new Desk();
			assigned.id = 1;
			assigned.clerk = clerk;
			session.persist( assigned );
			final var vacant = new Desk();
			vacant.id = 2;
			session.persist( vacant );
		} );
		scope.inTransaction( session -> {
			final var tuples = session.createSelectionQuery( """
					select d.id as deskId, fk(d.clerk) as clerkKey, fk(d.clerk) as repeatedKey
					from ProjectionDesk d order by d.id
					""", Tuple.class ).getResultList();
			assertEquals( 2, tuples.size() );
			assertEquals( 1, tuples.get( 0 ).get( "deskId", Integer.class ) );
			assertEquals( key, tuples.get( 0 ).get( "clerkKey", ClerkKey.class ) );
			assertEquals( key, tuples.get( 0 ).get( "repeatedKey", ClerkKey.class ) );
			assertEquals( 2, tuples.get( 1 ).get( "deskId", Integer.class ) );
			assertNull( tuples.get( 1 ).get( "clerkKey", ClerkKey.class ) );
			assertEquals( List.of( 1 ), session.createSelectionQuery(
					"select d.id from ProjectionDesk d where fk(d.clerk) = :key", Integer.class )
					.setParameter( "key", key ).getResultList() );
		} );
	}

	@Embeddable
	record ClerkKey(@Column(name = "badge_num") int badgeNumber, @Column(name = "branch_id") int branchId) {
	}

	@Entity(name = "ProjectionClerk")
	static class Clerk {
		@EmbeddedId ClerkKey id;
	}

	@Entity(name = "ProjectionDesk")
	static class Desk {
		@Id int id;
		@ManyToOne
		@JoinColumns({
				@JoinColumn(name = "clerk_num", referencedColumnName = "badge_num"),
				@JoinColumn(name = "clerk_branch", referencedColumnName = "branch_id")
		})
		Clerk clerk;
	}
}
