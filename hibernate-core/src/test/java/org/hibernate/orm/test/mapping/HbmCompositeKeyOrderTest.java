package org.hibernate.orm.test.mapping;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-20631")
@DomainModel(xmlMappings = "org/hibernate/orm/test/mapping/hbm-composite-key-order.hbm.xml")
@SessionFactory
class HbmCompositeKeyOrderTest {
	@Test
	void associationUsesCompositeIdentifierOrder(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "insert into hbm_order_location (dest) values ('A'), ('B')" ).executeUpdate();
			session.createNativeMutationQuery( """
					insert into hbm_order_line (dest, facility, description)
					values ('A', 'B', 'first'), ('B', 'A', 'second')
					""" ).executeUpdate();
			session.createNativeMutationQuery( """
					insert into hbm_order_machine (machine_id, udest, ufacility)
					values (1, 'A', 'B'), (2, 'B', 'A'), (3, 'A', 'A')
					""" ).executeUpdate();
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select l.description from HbmOrderMachine m left join m.parentLine l order by m.machineId",
					String.class
			).getResultList() ).containsExactly( "first", "second", null );
		} );
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "delete from hbm_order_machine" ).executeUpdate();
			session.createNativeMutationQuery( "delete from hbm_order_line" ).executeUpdate();
			session.createNativeMutationQuery( "delete from hbm_order_location" ).executeUpdate();
		} );
	}
}
