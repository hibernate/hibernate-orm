package org.hibernate.orm.test.envers.integration;

import java.io.Serializable;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnversTest
@Jpa(annotatedClasses = { AuditPointLookupSubqueryTest.Item.class, AuditPointLookupSubqueryTest.CompoundItem.class },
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

	@Test
	void compositeIdentifiersAndDeletedRevisions(EntityManagerFactoryScope scope) {
		final CompoundId first = new CompoundId( 1L, 1L );
		final CompoundId second = new CompoundId( 1L, 2L );
		scope.inTransaction( entityManager -> entityManager.persist( new CompoundItem( first, "first" ) ) );
		scope.inTransaction( entityManager -> entityManager.persist( new CompoundItem( second, "second" ) ) );
		scope.inTransaction( entityManager -> entityManager.find( CompoundItem.class, first ).label = "updated" );
		scope.inTransaction( entityManager -> entityManager.remove( entityManager.find( CompoundItem.class, first ) ) );

		final var inspector = scope.getStatementInspector( SQLStatementInspector.class );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var firstRevisions = reader.getRevisions( CompoundItem.class, first );
			final var secondRevisions = reader.getRevisions( CompoundItem.class, second );
			assertEquals( 3, firstRevisions.size() );
			assertNull( reader.find( CompoundItem.class, second, firstRevisions.get( 0 ) ) );
			assertEquals( "first", reader.find( CompoundItem.class, first, secondRevisions.get( 0 ) ).label );
			inspector.clear();
			assertEquals( "updated", reader.find( CompoundItem.class, first, firstRevisions.get( 1 ) ).label );
			assertFalse( inspector.getSqlQueries().isEmpty() );
			final Pattern compositeCorrelation = Pattern.compile(
					"\\b\\w+\\.(partOne|partTwo)\\s*=\\s*\\w+\\.\\1\\b",
					Pattern.CASE_INSENSITIVE
			);
			for ( String sql : inspector.getSqlQueries() ) {
				if ( sql.contains( "max(" ) ) {
					assertFalse( compositeCorrelation.matcher( sql ).find(), sql );
				}
			}
			assertEquals( "second", reader.find( CompoundItem.class, second, firstRevisions.get( 1 ) ).label );
			assertNull( reader.find( CompoundItem.class, first, firstRevisions.get( 2 ) ) );
			assertEquals( "second", reader.find( CompoundItem.class, second, firstRevisions.get( 2 ) ).label );
		} );
		scope.inTransaction( entityManager -> {
			final var reader = AuditReaderFactory.get( entityManager );
			final var revisions = reader.getRevisions( CompoundItem.class, first );
			assertNotNull( reader.find( CompoundItem.class, CompoundItem.class.getName(), first, revisions.get( 2 ), true ) );
		} );
	}

	@Embeddable
	public static class CompoundId implements Serializable {
		Long partOne;
		Long partTwo;

		protected CompoundId() {
		}

		CompoundId(Long partOne, Long partTwo) {
			this.partOne = partOne;
			this.partTwo = partTwo;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof CompoundId id
					&& Objects.equals( partOne, id.partOne )
					&& Objects.equals( partTwo, id.partTwo );
		}

		@Override
		public int hashCode() {
			return Objects.hash( partOne, partTwo );
		}
	}

	@Entity(name = "AuditPointLookupCompoundItem")
	@Audited
	public static class CompoundItem {
		@EmbeddedId
		CompoundId id;
		String label;

		protected CompoundItem() {
		}

		CompoundItem(CompoundId id, String label) {
			this.id = id;
			this.label = label;
		}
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
