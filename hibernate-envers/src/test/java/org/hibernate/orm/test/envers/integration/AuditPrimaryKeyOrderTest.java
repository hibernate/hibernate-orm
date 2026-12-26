package org.hibernate.orm.test.envers.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.Session;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.AuditTable;
import org.hibernate.envers.Audited;

import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnversTest
@Jpa(annotatedClasses = AuditPrimaryKeyOrderTest.Item.class)
@RequiresDialect(H2Dialect.class)
class AuditPrimaryKeyOrderTest {
	@Test
	void auditPrimaryKeyStartsWithEntityIdentifier(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<String> columns = em.unwrap( Session.class ).doReturningWork( connection -> {
				final var metadata = connection.getMetaData();
				final var ordered = new TreeMap<Short, String>();
				try ( var keys = metadata.getPrimaryKeys( connection.getCatalog(), connection.getSchema(), "AUDIT_ORDER_ITEM_AUD" ) ) {
					while ( keys.next() ) {
						ordered.put( keys.getShort( "KEY_SEQ" ), keys.getString( "COLUMN_NAME" ) );
					}
				}
				return new ArrayList<>( ordered.values() );
			} );
			assertEquals( List.of( "ITEM_ID", "REV" ), columns );
		} );
	}

	@Test
	void multiRevisionLookup(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			final Item item = new Item();
			item.id = 1L;
			item.label = "first";
			em.persist( item );
		} );
		scope.inTransaction( em -> em.find( Item.class, 1L ).label = "second" );
		scope.inTransaction( em -> {
			final var reader = AuditReaderFactory.get( em );
			final var revisions = reader.getRevisions( Item.class, 1L );
			assertEquals( 2, revisions.size() );
			assertTrue( revisions.get( 0 ).longValue() < revisions.get( 1 ).longValue() );
			assertEquals( "first", reader.find( Item.class, 1L, revisions.get( 0 ) ).label );
			assertEquals( "second", reader.find( Item.class, 1L, revisions.get( 1 ) ).label );
		} );
	}

	@Entity(name = "AuditOrderItem")
	@Table(name = "audit_order_item")
	@Audited
	@AuditTable(value = "audit_order_item_aud")
	public static class Item {
		@Id
		@Column(name = "item_id")
		Long id;
		String label;
	}
}
