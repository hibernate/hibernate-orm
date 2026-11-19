package org.hibernate.orm.test.stateless;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import org.hibernate.Hibernate;
import org.hibernate.Length;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.rowset.serial.SerialBlob;
import java.sql.Blob;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Upserting a {@code byte[]} mapped to a BLOB which is longer than 32767 bytes fails
 * on Oracle with ORA-01461, because the value is bound with {@code setBytes()} and
 * the parameter is selected in the {@code using} clause of the {@code merge} statement.
 */
@JiraKey("HHH-21162")
@SessionFactory
@DomainModel(annotatedClasses = {UpsertLongBlobTest.BlobEntity.class, UpsertLongBlobTest.SecondaryBlobEntity.class,
		UpsertLongBlobTest.VariantsEntity.class})
public class UpsertLongBlobTest {
	// 32767 is the maximum size of a RAW bind
	static final byte[] CONTENT_SHORT = repeatedSequence( 32767 );
	static final byte[] CONTENT_LONG = repeatedSequence( 32768 );

	@BeforeEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	// ---- controls ---------------------------------------------------------

	@Test
	void insertLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new BlobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void updateLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new BlobEntity( 1, new byte[] {1} ) ) );
		scope.inStatelessTransaction( s -> s.update( new BlobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void upsertShort(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new BlobEntity( 1, CONTENT_SHORT ) ) );
		assertContent( scope, 1, CONTENT_SHORT );
	}

	// ---- the problem --------------------------------------------------------

	@Test
	void upsertLongNewRow(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new BlobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void upsertLongExistingRow(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new BlobEntity( 1, new byte[] {1} ) ) );
		scope.inStatelessTransaction( s -> s.upsert( new BlobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	/**
	 * An attribute of type {@link Blob} is bound through {@code setBinaryStream(int, InputStream, long)}
	 * on Oracle (see {@code LobSupport#useInputStreamToInsertBlob()}), which fails just like {@code setBytes()}
	 */
	@Test
	void upsertShortBlobLocator(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 )
				.blob( Hibernate.getLobHelper().createBlob( CONTENT_SHORT ) ) ) );
		assertBlob( scope, 1, CONTENT_SHORT );
	}

	@Test
	void upsertLongBlobLocator(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 )
				.blob( Hibernate.getLobHelper().createBlob( CONTENT_LONG ) ) ) );
		assertBlob( scope, 1, CONTENT_LONG );
	}

	/**
	 * A {@link Blob} implementation which is neither from Hibernate ORM nor from the JDBC driver
	 */
	@Test
	void upsertLongForeignBlob(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> {
			try {
				s.upsert( new VariantsEntity( 1 ).blob( new SerialBlob( CONTENT_LONG ) ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
		assertBlob( scope, 1, CONTENT_LONG );
	}

	/**
	 * A {@link Blob} which was read from the database can be written through an upsert
	 */
	@Test
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = "HSQLDB rejects the stream of a LOB locator as parameter value")
	void upsertLongBlobReadFromDatabase(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new VariantsEntity( 1 )
				.blob( Hibernate.getLobHelper().createBlob( CONTENT_LONG ) ) ) );
		scope.inStatelessTransaction( s -> {
			final VariantsEntity existing = s.get( VariantsEntity.class, 1 );
			s.upsert( new VariantsEntity( 2 ).blob( existing.blob ) );
		} );
		assertBlob( scope, 2, CONTENT_LONG );
	}

	// ---- byte[] without @Lob, but with a length which requires a LOB --------

	@Test
	void upsertLong16(SessionFactoryScope scope) {
		// With MAX_STRING_SIZE=EXTENDED this is a raw(32767) column on Oracle, otherwise a blob,
		// so don't use a value which needs more than 32767 bytes
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 ).long16( CONTENT_SHORT ) ) );
		scope.inStatelessTransaction(
				s -> assertArrayEquals( CONTENT_SHORT, s.get( VariantsEntity.class, 1 ).long16 ) );
	}

	@Test
	void upsertLong32(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 ).long32( CONTENT_LONG ) ) );
		scope.inStatelessTransaction(
				s -> assertArrayEquals( CONTENT_LONG, s.get( VariantsEntity.class, 1 ).long32 ) );
	}

	@Test
	void insertLong32(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new VariantsEntity( 1 ).long32( CONTENT_LONG ) ) );
		scope.inStatelessTransaction(
				s -> assertArrayEquals( CONTENT_LONG, s.get( VariantsEntity.class, 1 ).long32 ) );
	}

	// ---- same root cause, but with a stateful session ---------------------

	/**
	 * Updates of a secondary table go through the same {@code OptionalTableUpdate}
	 * and thus the same {@code merge} statement.
	 */
	@Test
	void secondaryTableUpdateLong(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new SecondaryBlobEntity( 1, new byte[] {1} ) ) );
		scope.inTransaction( s -> s.find( SecondaryBlobEntity.class, 1 ).content = CONTENT_LONG );
		scope.inTransaction(
				s -> assertArrayEquals( CONTENT_LONG, s.find( SecondaryBlobEntity.class, 1 ).content ) );
	}

	// ---- HQL: the parameter is a direct column value or part of a select ----

	@Test
	@JiraKey("HHH-21359")
	void hqlUpdateLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new BlobEntity( 1, new byte[] {1} ) ) );
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery( "update BlobEntity set content = :content where id = 1" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	@JiraKey("HHH-21359")
	void hqlInsertValuesLong(SessionFactoryScope scope) {
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery( "insert into BlobEntity (id, content) values (1, :content)" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	@JiraKey("HHH-21359")
	void hqlInsertSelectLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new BlobEntity( 1, new byte[] {1} ) ) );
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery(
								"insert into BlobEntity (id, content) select e.id + 1, :content from BlobEntity e" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 2, CONTENT_LONG );
	}

	private static void assertContent(SessionFactoryScope scope, int id, byte[] expected) {
		scope.inStatelessTransaction( s -> assertArrayEquals( expected, s.get( BlobEntity.class, id ).content ) );
	}

	private static void assertBlob(SessionFactoryScope scope, int id, byte[] expected) {
		scope.inStatelessTransaction( s -> {
			try {
				final Blob blob = s.get( VariantsEntity.class, id ).blob;
				assertArrayEquals( expected, blob.getBytes( 1, (int) blob.length() ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
	}

	private static byte[] repeatedSequence(int length) {
		final byte[] bytes = new byte[length];
		for ( int i = 0; i < length; i++ ) {
			bytes[i] = (byte) ( i % 10 );
		}
		return bytes;
	}

	@Entity(name = "BlobEntity")
	@Table(name = "UpsertLongBlobEntity")
	static class BlobEntity {
		@Id
		int id;
		@Lob
		byte[] content;

		BlobEntity() {
		}

		BlobEntity(int id, byte[] content) {
			this.id = id;
			this.content = content;
		}
	}

	@Entity(name = "SecondaryBlobEntity")
	@Table(name = "UpsertLongBlobPrimary")
	@SecondaryTable(name = "UpsertLongBlobSecondary")
	static class SecondaryBlobEntity {
		@Id
		int id;
		@Lob
		@Column(table = "UpsertLongBlobSecondary", length = Length.LONG32)
		byte[] content;

		SecondaryBlobEntity() {
		}

		SecondaryBlobEntity(int id, byte[] content) {
			this.id = id;
			this.content = content;
		}
	}

	@Entity(name = "VariantsEntity")
	@Table(name = "UpsertLongBlobVariants")
	static class VariantsEntity {
		@Id
		int id;
		@Column(name = "blob_")
		Blob blob;
		@Column(length = Length.LONG16)
		byte[] long16;
		@Column(length = Length.LONG32)
		byte[] long32;

		VariantsEntity() {
		}

		VariantsEntity(int id) {
			this.id = id;
		}

		VariantsEntity blob(Blob blob) {
			this.blob = blob;
			return this;
		}

		VariantsEntity long16(byte[] long16) {
			this.long16 = long16;
			return this;
		}

		VariantsEntity long32(byte[] long32) {
			this.long32 = long32;
			return this;
		}
	}
}
