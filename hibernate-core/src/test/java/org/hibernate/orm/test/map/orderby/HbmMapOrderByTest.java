package org.hibernate.orm.test.map.orderby;

import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code order-by} attribute of a {@code <map>} in {@code hbm.xml}.
 */
@JiraKey("HHH-13423")
@DomainModel(xmlMappings = "org/hibernate/orm/test/map/orderby/Owner.hbm.xml")
@SessionFactory(useCollectingStatementInspector = true)
public class HbmMapOrderByTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testOrderBy(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner();
			owner.setId( 1L );
			owner.getValues().put( "a", "1" );
			owner.getValues().put( "b", "3" );
			owner.getValues().put( "c", "2" );
			session.persist( owner );
		} );

		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final Owner owner = session.find( Owner.class, 1L );
			inspector.clear();
			assertThat( owner.getValues().values() ).containsExactly( "3", "2", "1" );
			assertThat( inspector.getSqlQueries() ).hasSize( 1 );
			assertThat( inspector.getSqlQueries().get( 0 ) ).containsIgnoringCase( "order by" );
		} );
	}
}
