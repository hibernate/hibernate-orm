package org.hibernate.orm.test.ondelete.toone;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@DomainModel(
		annotatedClasses = {
				SpannerOnDeleteSetNullTest.SpOdsnParent.class,
				SpannerOnDeleteSetNullTest.SpOdsnChild.class,
				SpannerOnDeleteSetNullTest.SpOdsnDefaultChild.class,
				SpannerOnDeleteSetNullTest.SpOdsnRestrictChild.class
		}
)
@ServiceRegistry(
		settings = @Setting(name = AvailableSettings.HBM2DDL_HALT_ON_ERROR, value = "true")
)
@SessionFactory
@RequiresDialect(SpannerDialect.class)
@RequiresDialect(SpannerPostgreSQLDialect.class)
public class SpannerOnDeleteSetNullTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testOnDeleteSetNull(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			SpOdsnParent parent = new SpOdsnParent();
			parent.id = 1L;
			session.persist( parent );

			SpOdsnChild child = new SpOdsnChild();
			child.id = 1L;
			child.parent = parent;
			session.persist( child );
		} );

		scope.inTransaction( session -> {
			assertNotNull( session.find( SpOdsnChild.class, 1L ).parent );
		} );

		scope.inTransaction( session -> {
			int deleted = session.createMutationQuery( "delete from SpOdsnParent where id = 1" ).executeUpdate();
			assertEquals( 1, deleted );
		} );

		scope.inTransaction( session -> {
			Object parentId = session.createNativeQuery(
					"select parent_id from SpOdsnChild where id = 1",
					Object.class
			).getSingleResult();
			assertNull( parentId, "ON DELETE SET NULL must null child.parent_id at DB level" );
			assertNull( session.find( SpOdsnParent.class, 1L ) );
		} );
	}

	@Entity(name = "SpOdsnParent")
	public static class SpOdsnParent {
		@Id
		private Long id;

		private String name;
	}

	@Entity(name = "SpOdsnChild")
	public static class SpOdsnChild {
		@Id
		private Long id;

		@ManyToOne
		@OnDelete(action = OnDeleteAction.SET_NULL)
		private SpOdsnParent parent;
	}

	@Entity(name = "SpOdsnDefaultChild")
	public static class SpOdsnDefaultChild {
		@Id
		private Long id;

		@ManyToOne
		@OnDelete(action = OnDeleteAction.SET_DEFAULT)
		private SpOdsnParent parent;
	}

	@Entity(name = "SpOdsnRestrictChild")
	public static class SpOdsnRestrictChild {
		@Id
		private Long id;

		@ManyToOne
		@OnDelete(action = OnDeleteAction.RESTRICT)
		private SpOdsnParent parent;
	}
}
