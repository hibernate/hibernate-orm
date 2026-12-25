package org.hibernate.orm.test.envers.integration;

import java.util.List;
import java.util.regex.Pattern;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.AuditTable;
import org.hibernate.envers.Audited;

import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnversTest
@Jpa(annotatedClasses = AuditPointLookupSubqueryTest.Item.class,
		integrationSettings = @Setting(name = AvailableSettings.STATEMENT_INSPECTOR,
				value = "org.hibernate.testing.jdbc.SQLStatementInspector"))
class AuditPointLookupSubqueryTest {
	private static final Pattern ID_CORRELATION = Pattern.compile( "\\b\\w+\\.id\\s*=\\s*\\w+\\.id\\b", Pattern.CASE_INSENSITIVE );

	@Test
	void pointLookupDoesNotRequireIdCorrelation(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			entityManager.persist( new Item( 1L, "first" ) );
			entityManager.persist( new Item( 2L, "second" ) );
		} );
		scope.inTransaction( entityManager -> entityManager.find( Item.class, 1L ).label = "updated" );

		final var inspector = scope.getStatementInspector( SQLStatementInspector.class );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( Item.class, 1L );
			final Number revision = revisions.get( revisions.size() - 1 );
			inspector.clear();
			final List<Item> items = reader.createQuery().forEntitiesAtRevision( Item.class, revision ).getResultList();
			assertEquals( List.of( "second", "updated" ), items.stream().map( item -> item.label ).sorted().toList() );
			for ( String sql : inspector.getSqlQueries() ) {
				if ( sql.contains( "max(" ) ) {
					assertTrue( ID_CORRELATION.matcher( sql ).find(), sql );
				}
			}
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( Item.class, 1L );
			final Number revision = revisions.get( revisions.size() - 1 );
			inspector.clear();
			assertEquals( "updated", reader.find( Item.class, 1L, revision ).label );
			assertFalse( inspector.getSqlQueries().isEmpty() );
			for ( String sql : inspector.getSqlQueries() ) {
				if ( sql.contains( "max(" ) ) {
					assertFalse( ID_CORRELATION.matcher( sql ).find(), sql );
				}
			}
		} );
	}

	@Entity(name = "AuditPointLookupItem")
	@Table(name = "hhh17252_item")
	@Audited
	@AuditTable(value = "hhh17252_item_aud")
	public static class Item {
		@Id
		Long id;
		String label;

		protected Item() {
		}

		Item(Long id, String label) {
			this.id = id;
			this.label = label;
		}
	}
}
