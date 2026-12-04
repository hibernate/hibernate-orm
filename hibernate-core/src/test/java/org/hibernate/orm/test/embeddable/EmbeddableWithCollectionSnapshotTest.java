package org.hibernate.orm.test.embeddable;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Persisting an entity that references a detached entity with an assigned id and
 * no version reads the detached entity's database snapshot. That snapshot must
 * also work when the detached entity embeds a component with primitive fields and
 * a collection.
 */
@DomainModel(
		annotatedClasses = {
				EmbeddableWithCollectionSnapshotTest.Organization.class,
				EmbeddableWithCollectionSnapshotTest.Plan.class,
				EmbeddableWithCollectionSnapshotTest.Product.class,
				EmbeddableWithCollectionSnapshotTest.Job.class,
				EmbeddableWithCollectionSnapshotTest.Club.class,
				EmbeddableWithCollectionSnapshotTest.Membership.class,
				EmbeddableWithCollectionSnapshotTest.PaidMembership.class,
				EmbeddableWithCollectionSnapshotTest.Perk.class,
				EmbeddableWithCollectionSnapshotTest.Event.class
		}
)
@SessionFactory(useCollectingStatementObserver = true)
@JiraKey("HHH-21328")
public class EmbeddableWithCollectionSnapshotTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testPersistReferenceToDetachedEntity(SessionFactoryScope scope) {
		final Organization organization = persistOrganization( scope );

		scope.inTransaction( session -> session.persist( new Job( 1L, organization ) ) );

		scope.inTransaction( session -> {
			final Job job = session.find( Job.class, 1L );
			assertThat( job.organization.id ).isEqualTo( 1L );
			assertThat( job.organization.subscription.limitQuantity ).isEqualTo( 3 );
			assertThat( job.organization.subscription.canInviteUsers ).isTrue();
			assertThat( job.organization.subscription.products ).hasSize( 1 );
		} );
	}

	@Test
	public void testSnapshotHoldsEmbeddedState(SessionFactoryScope scope) {
		persistOrganization( scope );

		scope.inTransaction( session -> {
			final EntityPersister persister =
					session.getFactory().getMappingMetamodel().getEntityDescriptor( Organization.class );
			final Object[] snapshot =
					session.getPersistenceContextInternal().getDatabaseSnapshot( 1L, persister );
			final int subscriptionIndex = persister.findAttributeMapping( "subscription" ).getStateArrayPosition();
			// the basic values and the foreign key of the plan, but no collection
			assertThat( (Object[]) snapshot[subscriptionIndex] ).containsExactlyInAnyOrder( true, 3, 1L, null );

			final Organization organization = session.find( Organization.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( organization ), organization, session ) )
					.isNull();

			organization.subscription.limitQuantity = 4;
			assertThat( persister.findModified( snapshot, persister.getValues( organization ), organization, session ) )
					.containsExactly( subscriptionIndex );
		} );
	}

	@Test
	@JiraKey("HHH-21357")
	public void testPolymorphicSnapshotDoesNotLoadCollection(SessionFactoryScope scope) {
		final Club club = new Club( 1L );
		final PaidMembership membership = new PaidMembership();
		membership.limitQuantity = 3;
		membership.seats = 10;
		membership.plan = new Plan( 1L );
		membership.perks.add( new Perk( 1L, "lounge" ) );
		club.membership = membership;
		scope.inTransaction( session -> {
			session.persist( membership.plan );
			session.persist( club );
		} );

		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( Club.class );
			final Object[] snapshot = session.getPersistenceContextInternal().getDatabaseSnapshot( 1L, persister );
			final int membershipIndex = persister.findAttributeMapping( "membership" ).getStateArrayPosition();
			assertThat( (Object[]) snapshot[membershipIndex] ).containsExactly( 3, null, 1L, 10, PaidMembership.class );
			observer.assertQueries().hasSize( 1 );
			observer.assertQuery( 0 ).doesNotContain( "club_perk" );
			assertThat( persister.findModified( snapshot, persister.getValues( club ), club, session ) ).isNull();
		} );
	}

	@Test
	public void testPersistReferenceToDetachedEntityWithPolymorphicEmbeddable(SessionFactoryScope scope) {
		final Club club = new Club( 1L );
		final PaidMembership membership = new PaidMembership();
		membership.limitQuantity = 3;
		membership.seats = 10;
		membership.perks.add( new Perk( 1L, "lounge" ) );
		club.membership = membership;
		scope.inTransaction( session -> session.persist( club ) );

		scope.inTransaction( session -> session.persist( new Event( 1L, club ) ) );

		scope.inTransaction( session -> {
			final Event event = session.find( Event.class, 1L );
			assertThat( event.club.membership ).isInstanceOf( PaidMembership.class );
			assertThat( event.club.membership.limitQuantity ).isEqualTo( 3 );
			assertThat( ( (PaidMembership) event.club.membership ).seats ).isEqualTo( 10 );
			assertThat( event.club.membership.perks ).hasSize( 1 );
		} );
	}

	private static Organization persistOrganization(SessionFactoryScope scope) {
		final Organization organization = new Organization( 1L );
		organization.subscription.limitQuantity = 3;
		organization.subscription.canInviteUsers = true;
		organization.subscription.products.add( new Product( 1L, "pro" ) );
		organization.subscription.plan = new Plan( 1L );
		scope.inTransaction( session -> {
			session.persist( organization.subscription.plan );
			session.persist( organization );
		} );
		return organization;
	}

	@Entity(name = "Organization")
	@Table(name = "organization")
	public static class Organization {
		@Id
		Long id;

		@Embedded
		Subscription subscription = new Subscription();

		public Organization() {
		}

		public Organization(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class Subscription {
		@Column(name = "limit_quantity", nullable = false)
		int limitQuantity;

		@Column(name = "can_invite_users", nullable = false)
		boolean canInviteUsers;

		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
		@JoinColumn(name = "organization_id", nullable = false)
		List<Product> products = new ArrayList<>();

		@ManyToOne(fetch = FetchType.LAZY)
		Plan plan;
	}

	@Entity(name = "Plan")
	@Table(name = "subscription_plan")
	public static class Plan {
		@Id
		Long id;

		public Plan() {
		}

		public Plan(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Product")
	@Table(name = "subscription_product")
	public static class Product {
		@Id
		Long id;

		String name;

		public Product() {
		}

		public Product(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Job")
	@Table(name = "job")
	public static class Job {
		@Id
		Long id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "organization_id", nullable = false)
		Organization organization;

		public Job() {
		}

		public Job(Long id, Organization organization) {
			this.id = id;
			this.organization = organization;
		}
	}

	@Entity(name = "Club")
	@Table(name = "club")
	public static class Club {
		@Id
		Long id;

		@Embedded
		Membership membership;

		public Club() {
		}

		public Club(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	@DiscriminatorValue("base")
	@DiscriminatorColumn(name = "membership_type")
	public static class Membership {
		@Column(name = "limit_quantity")
		int limitQuantity;

		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "club_id")
		List<Perk> perks = new ArrayList<>();
	}

	@Embeddable
	@DiscriminatorValue("paid")
	public static class PaidMembership extends Membership {
		Integer seats;

		@ManyToOne(fetch = FetchType.LAZY)
		Plan plan;
	}

	@Entity(name = "Perk")
	@Table(name = "club_perk")
	public static class Perk {
		@Id
		Long id;

		String name;

		public Perk() {
		}

		public Perk(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Event")
	@Table(name = "club_event")
	public static class Event {
		@Id
		Long id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "club_id", nullable = false)
		Club club;

		public Event() {
		}

		public Event(Long id, Club club) {
			this.id = id;
			this.club = club;
		}
	}
}
