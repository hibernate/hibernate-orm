package org.hibernate.orm.test.stateless;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import org.hibernate.Hibernate;
import org.hibernate.Length;
import org.hibernate.annotations.Nationalized;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.rowset.serial.SerialClob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Upserting a {@code String} mapped to a CLOB which is longer than 32767 bytes fails
 * on Oracle with ORA-01461, because the value is bound with {@code setString()} and
 * the parameter is selected in the {@code using} clause of the {@code merge} statement.
 */
@JiraKey("HHH-20835")
@SessionFactory
@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "The jConnect driver does not support NCLOB parameters")
@DomainModel(annotatedClasses = {UpsertLongClobTest.ClobEntity.class, UpsertLongClobTest.SecondaryClobEntity.class,
		UpsertLongClobTest.VariantsEntity.class,
		UpsertLongClobTest.LengthEntity.class})
public class UpsertLongClobTest {
	// 32767 is the maximum size of a VARCHAR2 bind
	static final String CONTENT_SHORT = repeatedSequence( 32767 );
	static final String CONTENT_LONG = repeatedSequence( 32768 );

	@BeforeEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	// ---- controls ---------------------------------------------------------

	@Test
	void insertLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ClobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void updateLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ClobEntity( 1, "x" ) ) );
		scope.inStatelessTransaction( s -> s.update( new ClobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void upsertShort(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new ClobEntity( 1, CONTENT_SHORT ) ) );
		assertContent( scope, 1, CONTENT_SHORT );
	}

	// ---- the reported problem ---------------------------------------------

	@Test
	void upsertLongNewRow(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new ClobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	void upsertLongExistingRow(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ClobEntity( 1, "x" ) ) );
		scope.inStatelessTransaction( s -> s.upsert( new ClobEntity( 1, CONTENT_LONG ) ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	/**
	 * The limit is 32767 bytes, not characters
	 */
	@Test
	void upsertMultiByte(SessionFactoryScope scope) {
		// 3 bytes per char in UTF-8
		final String content = "\u20ac".repeat( 11000 );
		scope.inStatelessTransaction( s -> s.upsert( new ClobEntity( 1, content ) ) );
		assertContent( scope, 1, content );
	}

	/**
	 * An attribute of type {@link Clob} is bound through {@code setCharacterStream(int, Reader, long)}
	 * on Oracle (see {@code LobSupport#useInputStreamToInsertBlob()}), which fails just like {@code setString()}
	 */
	@Test
	void upsertLongClobLocator(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 )
				.clob( Hibernate.getLobHelper().createClob( CONTENT_LONG ) ) ) );
		scope.inStatelessTransaction( s -> {
			try {
				final Clob clob = s.get( VariantsEntity.class, 1 ).clob;
				assertEquals( CONTENT_LONG, clob.getSubString( 1, (int) clob.length() ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
	}

	/**
	 * Oracle doesn't support {@code cast(? as nclob)}, so this used to fail regardless of the size
	 */
	@Test
	void upsertShortNationalizedString(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 ).nationalized( "short" ) ) );
		scope.inStatelessTransaction( s -> assertEquals( "short", s.get( VariantsEntity.class, 1 ).nationalized ) );
	}

	/**
	 * In the default national character set of Oracle, the limit of 32767 bytes is reached with 16384 chars
	 */
	@Test
	void upsertLongNationalizedString(SessionFactoryScope scope) {
		final String content = CONTENT_LONG.substring( 0, 16384 );
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 ).nationalized( content ) ) );
		scope.inStatelessTransaction( s -> assertEquals( content, s.get( VariantsEntity.class, 1 ).nationalized ) );
	}

	/**
	 * As direct column value, a string of any size can be bound through {@code setNString()}
	 */
	@Test
	void insertAndUpdateLongNationalizedString(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new VariantsEntity( 1 ).nationalized( CONTENT_LONG ) ) );
		scope.inStatelessTransaction(
				s -> assertEquals( CONTENT_LONG, s.get( VariantsEntity.class, 1 ).nationalized ) );
		final String content = CONTENT_LONG + CONTENT_LONG;
		scope.inStatelessTransaction( s -> s.update( new VariantsEntity( 1 ).nationalized( content ) ) );
		scope.inStatelessTransaction( s -> assertEquals( content, s.get( VariantsEntity.class, 1 ).nationalized ) );
	}

	@Test
	void upsertLongNClobLocator(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new VariantsEntity( 1 )
				.nclob( Hibernate.getLobHelper().createNClob( CONTENT_LONG ) ) ) );
		scope.inStatelessTransaction( s -> {
			try {
				final NClob nclob = s.get( VariantsEntity.class, 1 ).nclob;
				assertEquals( CONTENT_LONG, nclob.getSubString( 1, (int) nclob.length() ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
	}

	/**
	 * A {@link Clob} implementation which is neither from Hibernate ORM nor from the JDBC driver
	 */
	@Test
	void upsertLongForeignClob(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> {
			try {
				s.upsert( new VariantsEntity( 1 ).clob( new SerialClob( CONTENT_LONG.toCharArray() ) ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
		scope.inStatelessTransaction( s -> {
			try {
				final Clob clob = s.get( VariantsEntity.class, 1 ).clob;
				assertEquals( CONTENT_LONG, clob.getSubString( 1, (int) clob.length() ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
	}

	/**
	 * A {@link Clob} which was read from the database can be written through an upsert
	 */
	@Test
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = "HSQLDB rejects the stream of a LOB locator as parameter value")
	void upsertLongClobReadFromDatabase(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new VariantsEntity( 1 )
				.clob( Hibernate.getLobHelper().createClob( CONTENT_LONG ) )
				.nclob( Hibernate.getLobHelper().createNClob( CONTENT_LONG ) ) ) );
		scope.inStatelessTransaction( s -> {
			final VariantsEntity existing = s.get( VariantsEntity.class, 1 );
			s.upsert( new VariantsEntity( 2 ).clob( existing.clob ).nclob( existing.nclob ) );
		} );
		scope.inStatelessTransaction( s -> {
			try {
				final VariantsEntity copy = s.get( VariantsEntity.class, 2 );
				assertEquals( CONTENT_LONG, copy.clob.getSubString( 1, (int) copy.clob.length() ) );
				assertEquals( CONTENT_LONG, copy.nclob.getSubString( 1, (int) copy.nclob.length() ) );
			}
			catch (SQLException e) {
				throw new RuntimeException( e );
			}
		} );
	}

	// ---- strings without @Lob, but with a length which requires a LOB -------

	@Test
	void upsertLong16(SessionFactoryScope scope) {
		// With MAX_STRING_SIZE=EXTENDED this is a varchar2(32767 char) column on Oracle, otherwise a clob,
		// so don't use a value which needs more than 32767 bytes
		scope.inStatelessTransaction( s -> s.upsert( new LengthEntity( 1 ).long16( CONTENT_SHORT ) ) );
		scope.inStatelessTransaction( s -> assertEquals( CONTENT_SHORT, s.get( LengthEntity.class, 1 ).long16 ) );
	}

	@Test
	void upsertLong32(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.upsert( new LengthEntity( 1 ).long32( CONTENT_LONG ) ) );
		scope.inStatelessTransaction( s -> assertEquals( CONTENT_LONG, s.get( LengthEntity.class, 1 ).long32 ) );
	}

	@Test
	void upsertLong32MultiByte(SessionFactoryScope scope) {
		final String content = "\u20ac".repeat( 11000 );
		scope.inStatelessTransaction( s -> s.upsert( new LengthEntity( 1 ).long32( content ) ) );
		scope.inStatelessTransaction( s -> assertEquals( content, s.get( LengthEntity.class, 1 ).long32 ) );
	}

	@Test
	void insertLong32(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new LengthEntity( 1 ).long32( CONTENT_LONG ) ) );
		scope.inStatelessTransaction( s -> assertEquals( CONTENT_LONG, s.get( LengthEntity.class, 1 ).long32 ) );
	}

	@Test
	void upsertLong32Nationalized(SessionFactoryScope scope) {
		final String content = CONTENT_LONG.substring( 0, 16384 );
		scope.inStatelessTransaction( s -> s.upsert( new LengthEntity( 1 ).long32Nationalized( content ) ) );
		scope.inStatelessTransaction(
				s -> assertEquals( content, s.get( LengthEntity.class, 1 ).long32Nationalized ) );
	}

	// ---- same root cause, but with a stateful session ---------------------

	/**
	 * Updates of a secondary table go through the same {@code OptionalTableUpdate}
	 * and thus the same {@code merge} statement.
	 */
	@Test
	void secondaryTableUpdateLong(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new SecondaryClobEntity( 1, "x" ) ) );
		scope.inTransaction( s -> s.find( SecondaryClobEntity.class, 1 ).content = CONTENT_LONG );
		scope.inTransaction( s -> assertEquals( CONTENT_LONG, s.find( SecondaryClobEntity.class, 1 ).content ) );
	}

	// ---- HQL: the parameter is a direct column value or part of a select ----

	@Test
	@JiraKey("HHH-21359")
	void hqlUpdateLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ClobEntity( 1, "x" ) ) );
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery( "update ClobEntity set content = :content where id = 1" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	@JiraKey("HHH-21359")
	void hqlUpdateLongNationalizedString(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new VariantsEntity( 1 ) ) );
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery( "update VariantsEntity set nationalized = :content where id = 1" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		scope.inStatelessTransaction(
				s -> assertEquals( CONTENT_LONG, s.get( VariantsEntity.class, 1 ).nationalized ) );
	}

	@Test
	@JiraKey("HHH-21359")
	void hqlInsertValuesLong(SessionFactoryScope scope) {
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery( "insert into ClobEntity (id, content) values (1, :content)" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 1, CONTENT_LONG );
	}

	@Test
	@JiraKey("HHH-21359")
	void hqlInsertSelectLong(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ClobEntity( 1, "x" ) ) );
		scope.inTransaction( s -> assertEquals( 1,
				s.createMutationQuery(
								"insert into ClobEntity (id, content) select e.id + 1, :content from ClobEntity e" )
						.setParameter( "content", CONTENT_LONG )
						.executeUpdate() ) );
		assertContent( scope, 2, CONTENT_LONG );
	}

	private static void assertContent(SessionFactoryScope scope, int id, String expected) {
		scope.inStatelessTransaction( s -> assertEquals( expected, s.get( ClobEntity.class, id ).content ) );
	}

	private static String repeatedSequence(int length) {
		final String sequence = "0123456789";
		return sequence.repeat( length / sequence.length() + 1 ).substring( 0, length );
	}

	@Entity(name = "ClobEntity")
	@Table(name = "UpsertLongClobEntity")
	static class ClobEntity {
		@Id
		int id;
		@Lob
		String content;

		ClobEntity() {
		}

		ClobEntity(int id, String content) {
			this.id = id;
			this.content = content;
		}
	}

	@Entity(name = "SecondaryClobEntity")
	@Table(name = "UpsertLongClobPrimary")
	@SecondaryTable(name = "UpsertLongClobSecondary")
	static class SecondaryClobEntity {
		@Id
		int id;
		@Lob
		@Column(table = "UpsertLongClobSecondary", length = Length.LONG32)
		String content;

		SecondaryClobEntity() {
		}

		SecondaryClobEntity(int id, String content) {
			this.id = id;
			this.content = content;
		}
	}

	@Entity(name = "VariantsEntity")
	@Table(name = "UpsertLongClobVariants")
	static class VariantsEntity {
		@Id
		int id;
		Clob clob;
		@Lob
		@Nationalized
		String nationalized;
		NClob nclob;

		VariantsEntity() {
		}

		VariantsEntity(int id) {
			this.id = id;
		}

		VariantsEntity clob(Clob clob) {
			this.clob = clob;
			return this;
		}

		VariantsEntity nationalized(String nationalized) {
			this.nationalized = nationalized;
			return this;
		}

		VariantsEntity nclob(NClob nclob) {
			this.nclob = nclob;
			return this;
		}
	}

	@Entity(name = "LengthEntity")
	@Table(name = "UpsertLongClobLength")
	static class LengthEntity {
		@Id
		int id;
		@Column(length = Length.LONG16)
		String long16;
		@Column(length = Length.LONG32)
		String long32;
		@Nationalized
		@Column(length = Length.LONG32)
		String long32Nationalized;

		LengthEntity() {
		}

		LengthEntity(int id) {
			this.id = id;
		}

		LengthEntity long16(String long16) {
			this.long16 = long16;
			return this;
		}

		LengthEntity long32(String long32) {
			this.long32 = long32;
			return this;
		}

		LengthEntity long32Nationalized(String long32Nationalized) {
			this.long32Nationalized = long32Nationalized;
			return this;
		}
	}
}
