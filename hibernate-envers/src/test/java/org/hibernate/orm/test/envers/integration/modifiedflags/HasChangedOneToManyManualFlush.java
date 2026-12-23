package org.hibernate.orm.test.envers.integration.modifiedflags;

import java.util.HashSet;

import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.configuration.EnversSettings;
import org.hibernate.orm.test.envers.entities.onetomany.SetRefEdEntity;
import org.hibernate.orm.test.envers.entities.onetomany.SetRefIngEntity;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.hibernate.orm.test.envers.tools.TestTools.extractRevisionNumbers;
import static org.hibernate.orm.test.envers.tools.TestTools.makeList;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Based on the test case contributed by Artёm Basov in PR #5253.
 */
@JiraKey( "HHH-15480" )
@Jpa(
		integrationSettings = @Setting(name = EnversSettings.GLOBAL_WITH_MODIFIED_FLAG, value = "true"),
		annotatedClasses = { SetRefEdEntity.class, SetRefIngEntity.class }
)
public class HasChangedOneToManyManualFlush extends AbstractModifiedFlagsEntityTest {
	@Test
	void testNonOwningSideHasChanged(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			em.getTransaction().begin();
			final var entity = new SetRefEdEntity( 1, "Revision 1" );
			entity.setReffering( new HashSet<>() );
			em.persist( entity );
			em.getTransaction().commit();

			em.getTransaction().begin();
			final var referenced = em.find( SetRefEdEntity.class, 1 );
			referenced.setData( "Revision 2" );
			final var referring = new SetRefIngEntity( 1, "Revision 2", referenced );
			em.persist( referring );
			referenced.getReffering().add( referring );
			em.flush();
			referenced.setData( "Revision 2.1" );
			em.getTransaction().commit();

			// A subsequent scalar-only revision must not inherit the collection flag.
			em.getTransaction().begin();
			referenced.setData( "Revision 3" );
			em.getTransaction().commit();

			// Also exercise a collection change before the first scalar modification.
			em.getTransaction().begin();
			final var another = new SetRefIngEntity( 2, "Revision 4", referenced );
			em.persist( another );
			referenced.getReffering().add( another );
			em.flush();
			referenced.setData( "Revision 4" );
			em.flush();
			referenced.setData( "Revision 4.1" );
			em.getTransaction().commit();
		} );

		scope.inEntityManager( em -> {
			final var auditReader = AuditReaderFactory.get( em );
			assertEquals( makeList( 1, 2, 3, 4 ), extractRevisionNumbers(
					queryForPropertyHasChanged( auditReader, SetRefEdEntity.class, 1, "data" ) ) );
			assertEquals( makeList( 1, 2, 4 ), extractRevisionNumbers(
					queryForPropertyHasChanged( auditReader, SetRefEdEntity.class, 1, "reffering" ) ) );
		} );
	}
}
