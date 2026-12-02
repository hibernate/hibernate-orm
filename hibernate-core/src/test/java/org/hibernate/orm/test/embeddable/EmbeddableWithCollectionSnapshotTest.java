package org.hibernate.orm.test.embeddable;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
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
				EmbeddableWithCollectionSnapshotTest.Product.class,
				EmbeddableWithCollectionSnapshotTest.Job.class
		}
)
@SessionFactory
@JiraKey("HHH-21328")
public class EmbeddableWithCollectionSnapshotTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testPersistReferenceToDetachedEntity(SessionFactoryScope scope) {
		final Organization organization = new Organization( 1L );
		organization.subscription.limitQuantity = 3;
		organization.subscription.canInviteUsers = true;
		organization.subscription.products.add( new Product( 1L, "pro" ) );
		scope.inTransaction( session -> session.persist( organization ) );

		scope.inTransaction( session -> session.persist( new Job( 1L, organization ) ) );

		scope.inTransaction( session -> {
			final Job job = session.find( Job.class, 1L );
			assertThat( job.organization.id ).isEqualTo( 1L );
			assertThat( job.organization.subscription.limitQuantity ).isEqualTo( 3 );
			assertThat( job.organization.subscription.canInviteUsers ).isTrue();
			assertThat( job.organization.subscription.products ).hasSize( 1 );
		} );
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
}
