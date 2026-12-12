package org.hibernate.orm.test.annotations.indexcoll;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Emmanuel Bernard
 */
@DomainModel(
		annotatedClasses = {
				GenerationUser.class,
				GenerationGroup.class
		}
)
@SessionFactory
public class MapKeyTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var generation = new Generation();
			generation.setAge( "a" );
			generation.setCulture( "b" );
			generation.setSubGeneration( new Generation.SubGeneration( "description" ) );
			final var group = new GenerationGroup();
			group.setGeneration( generation );
			session.persist( group );
			final var user = new GenerationUser();
			user.getRef().put( generation, group );
			session.persist( user );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testMapKeyOnEmbeddedId(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					Generation c = new Generation();
					c.setAge( "a" );
					c.setCulture( "b" );
					c.setSubGeneration( new Generation.SubGeneration( "description" ) );
					GenerationGroup r = new GenerationGroup();
					r.setGeneration( c );
					session.persist( r );
					GenerationUser m = new GenerationUser();
					session.persist( m );
					m.getRef().put( c, r );
					session.flush();
					session.clear();

					m = session.find( GenerationUser.class, m.getId() );
					Generation cRead = m.getRef().keySet().iterator().next();
					assertThat( cRead.getAge() ).isEqualTo( "a" );
					assertThat( cRead.getSubGeneration().getDescription() ).isEqualTo( "description" );
				}
		);
	}

	@Test
	@JiraKey("HHH-21308")
	void testMapKeyPropertyProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var keyProperties = session.createQuery(
					"select key(g).age, key(g).subGeneration.description from GenerationUser u join u.ref g",
					Object[].class
			).getSingleResult();
			assertThat( keyProperties ).containsExactly( "a", "description" );
		} );
	}

	@Test
	@JiraKey("HHH-21308")
	void testWholeMapKeyProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var key = session.createQuery(
					"select key(g) from GenerationUser u join u.ref g",
					Generation.class
			).getSingleResult();
			assertThat( key.getAge() ).isEqualTo( "a" );
			assertThat( key.getCulture() ).isEqualTo( "b" );
			assertThat( key.getSubGeneration().getDescription() ).isEqualTo( "description" );
		} );
	}
}
