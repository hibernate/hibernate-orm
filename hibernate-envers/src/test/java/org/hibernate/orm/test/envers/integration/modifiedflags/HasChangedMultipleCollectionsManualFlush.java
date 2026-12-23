package org.hibernate.orm.test.envers.integration.modifiedflags;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;
import org.hibernate.envers.configuration.EnversSettings;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.hibernate.orm.test.envers.tools.TestTools.extractRevisionNumbers;
import static org.hibernate.orm.test.envers.tools.TestTools.makeList;
import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey( "HHH-15480" )
@Jpa(
		integrationSettings = @Setting(name = EnversSettings.GLOBAL_WITH_MODIFIED_FLAG, value = "true"),
		annotatedClasses = {
				HasChangedMultipleCollectionsManualFlush.Owner.class,
				HasChangedMultipleCollectionsManualFlush.Child.class
		}
)
public class HasChangedMultipleCollectionsManualFlush extends AbstractModifiedFlagsEntityTest {
	@Test
	void testMultipleCollectionFlags(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			em.getTransaction().begin();
			final var owner = new Owner();
			owner.id = 1;
			owner.data = "initial";
			em.persist( owner );
			em.getTransaction().commit();

			em.getTransaction().begin();
			addFirst( em, owner, 1 );
			addSecond( em, owner, 2 );
			em.flush();
			owner.data = "intermediate";
			em.flush();
			owner.data = "final";
			em.getTransaction().commit();

			em.getTransaction().begin();
			owner.data = "scalar";
			em.getTransaction().commit();

			em.getTransaction().begin();
			addFirst( em, owner, 3 );
			addSecond( em, owner, 4 );
			em.getTransaction().commit();

			em.getTransaction().begin();
			addFirst( em, owner, 5 );
			em.flush();
			owner.data = "temporary";
			em.flush();
			owner.data = "scalar";
			em.getTransaction().commit();
		} );

		scope.inEntityManager( em -> {
			final var auditReader = AuditReaderFactory.get( em );
			assertEquals( makeList( 1, 2, 3 ), extractRevisionNumbers(
					queryForPropertyHasChanged( auditReader, Owner.class, 1, "data" ) ) );
			assertEquals( makeList( 1, 2, 4, 5 ), extractRevisionNumbers(
					queryForPropertyHasChanged( auditReader, Owner.class, 1, "firstChildren" ) ) );
			assertEquals( makeList( 1, 2, 4 ), extractRevisionNumbers(
					queryForPropertyHasChanged( auditReader, Owner.class, 1, "secondChildren" ) ) );
		} );
	}

	private static void addFirst(EntityManager em, Owner owner, int id) {
		final var child = new Child();
		child.id = id;
		child.firstOwner = owner;
		owner.firstChildren.add( child );
		em.persist( child );
	}

	private static void addSecond(EntityManager em, Owner owner, int id) {
		final var child = new Child();
		child.id = id;
		child.secondOwner = owner;
		owner.secondChildren.add( child );
		em.persist( child );
	}

	@Entity(name = "DualCollectionOwner")
	@Audited
	public static class Owner {
		@Id
		private Integer id;
		private String data;

		@OneToMany(mappedBy = "firstOwner")
		private Set<Child> firstChildren = new HashSet<>();

		@OneToMany(mappedBy = "secondOwner")
		private Set<Child> secondChildren = new HashSet<>();
	}

	@Entity(name = "DualCollectionChild")
	@Audited
	public static class Child {
		@Id
		private Integer id;

		@ManyToOne
		@JoinColumn(name = "first_owner_id")
		private Owner firstOwner;

		@ManyToOne
		@JoinColumn(name = "second_owner_id")
		private Owner secondOwner;
	}
}
