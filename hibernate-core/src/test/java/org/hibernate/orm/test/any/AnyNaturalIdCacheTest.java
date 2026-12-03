package org.hibernate.orm.test.any;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cfg.AvailableSettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The natural-ID cache key of a reattached entity is built from its database snapshot,
 * also when the natural ID is an embeddable holding an {@link Any @Any}.
 */
@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@DomainModel(
		annotatedClasses = {
				AnyNaturalIdCacheTest.Person.class,
				AnyNaturalIdCacheTest.Owner.class
		}
)
@SessionFactory
@JiraKey("HHH-21328")
public class AnyNaturalIdCacheTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRemoveDetachedEntityWithAnyInMutableNaturalId(SessionFactoryScope scope) {
		final Owner detached = scope.fromTransaction( session -> {
			final Person person = new Person( 1L );
			session.persist( person );
			final Owner owner = new Owner( 1L );
			owner.key = new OwnerKey();
			owner.key.code = "a";
			owner.key.target = person;
			session.persist( owner );
			return owner;
		} );

		scope.inTransaction( session -> session.remove( detached ) );

		scope.inTransaction( session -> assertThat( session.find( Owner.class, 1L ) ).isNull() );
	}

	@Entity(name = "Person")
	@Table(name = "any_nid_person")
	public static class Person {
		@Id
		Long id;

		Person() {
		}

		Person(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class OwnerKey {
		String code;

		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;
	}

	@Entity(name = "Owner")
	@Table(name = "any_nid_owner")
	@NaturalIdCache
	public static class Owner {
		@Id
		Long id;

		@Embedded
		@NaturalId(mutable = true)
		OwnerKey key;

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}
}
