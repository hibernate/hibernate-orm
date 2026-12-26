package org.hibernate.orm.test.envers.integration;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.Session;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.AuditTable;
import org.hibernate.envers.Audited;
import org.hibernate.envers.SecondaryAuditTable;

import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnversTest
@Jpa(
		annotatedClasses = { CompositeAuditPrimaryKeyOrderTest.Root.class, CompositeAuditPrimaryKeyOrderTest.Child.class },
		integrationSettings = @Setting(name = "org.hibernate.envers.revision_field_name", value = "AUDIT_REV")
)
@RequiresDialect(H2Dialect.class)
class CompositeAuditPrimaryKeyOrderTest {
	@Test
	void compositeIdentifierPrecedesCustomRevisionField(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> em.unwrap( Session.class ).doWork( connection -> {
			final var key = primaryKeyColumns( connection, "AUDIT_ORDER_ROOT_AUD" );
			assertEquals( 3, key.size() );
			assertTrue( key.subList( 0, 2 ).containsAll( List.of( "KEY_FIRST", "KEY_SECOND" ) ) );
			assertEquals( "AUDIT_REV", key.get( 2 ) );
		} ) );
	}

	@Test
	void joinedAndSecondaryAuditRowsRemainReadable(EntityManagerFactoryScope scope) {
		final Key id = new Key( 1L, 2L );
		scope.inTransaction( em -> {
			final Child child = new Child();
			child.id = id;
			child.label = "first";
			child.details = "details";
			child.childValue = "child";
			em.persist( child );
		} );
		scope.inTransaction( em -> {
			final var child = em.find( Child.class, id );
			child.label = "second";
			child.details = "updated details";
			child.childValue = "updated child";
		} );
		scope.inTransaction( em -> {
			final var reader = AuditReaderFactory.get( em );
			final var revisions = reader.getRevisions( Child.class, id );
			assertEquals( 2, revisions.size() );
			final var first = reader.find( Child.class, id, revisions.get( 0 ) );
			assertEquals( "first", first.label );
			assertEquals( "details", first.details );
			assertEquals( "child", first.childValue );
			final var second = reader.find( Child.class, id, revisions.get( 1 ) );
			assertEquals( "second", second.label );
			assertEquals( "updated details", second.details );
			assertEquals( "updated child", second.childValue );
		} );
	}

	private static List<String> primaryKeyColumns(Connection connection, String table) throws SQLException {
		final var ordered = new TreeMap<Short, String>();
		try ( var keys = connection.getMetaData().getPrimaryKeys( connection.getCatalog(), connection.getSchema(), table ) ) {
			while ( keys.next() ) {
				ordered.put( keys.getShort( "KEY_SEQ" ), keys.getString( "COLUMN_NAME" ) );
			}
		}
		return new ArrayList<>( ordered.values() );
	}

	@Embeddable
	public static class Key implements Serializable {
		@Column(name = "key_first")
		Long first;
		@Column(name = "key_second")
		Long second;

		public Key() {
		}

		Key(Long first, Long second) {
			this.first = first;
			this.second = second;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Key key && Objects.equals( first, key.first ) && Objects.equals( second, key.second );
		}

		@Override
		public int hashCode() {
			return Objects.hash( first, second );
		}
	}

	@Entity(name = "AuditOrderRoot")
	@Table(name = "audit_order_root")
	@Inheritance(strategy = InheritanceType.JOINED)
	@SecondaryTable(name = "audit_order_details")
	@SecondaryAuditTable(secondaryTableName = "audit_order_details", secondaryAuditTableName = "audit_order_details_aud")
	@Audited
	@AuditTable(value = "audit_order_root_aud")
	public static class Root {
		@EmbeddedId
		Key id;
		String label;
		@Column(table = "audit_order_details")
		String details;
	}

	@Entity(name = "AuditOrderChild")
	@Table(name = "audit_order_child")
	@Audited
	@AuditTable(value = "audit_order_child_aud")
	public static class Child extends Root {
		String childValue;
	}
}
