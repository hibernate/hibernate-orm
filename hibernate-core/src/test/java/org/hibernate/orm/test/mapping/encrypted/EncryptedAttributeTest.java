package org.hibernate.orm.test.mapping.encrypted;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.OptimisticLocking;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.GenerationType.IDENTITY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.annotations.OptimisticLockType.DIRTY;

@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "5")
})
@MessageKeyInspection(
		logger = @Logger(loggerName = "org.hibernate.orm.jdbc.bind"),
		messageKey = "binding parameter")
@DomainModel(annotatedClasses = { EncryptedAttributeTest.Secret.class, EncryptedAttributeTest.GeneratedSecret.class })
@SessionFactory(useCollectingStatementInspector = true)
public class EncryptedAttributeTest {
	// Public test fixture, never a production key.
	static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
	private static final String TEXT = "Español 日本語 🔐";
	private static final byte[] BYTES = { 0, 1, -1, 0, 42, 0 };

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from GeneratedSecret" ).executeUpdate();
			session.createMutationQuery( "delete from Secret" ).executeUpdate();
		} );
	}

	@Test
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(SQLServerDialect.class)
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
	@RequiresDialect(MariaDBDialect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void connectionCheck(SessionFactoryScope scope) {
		// At bootstrap an unexpected SQL error would only produce a warning.
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final var check = dialect.getEncryptionSupport().getConnectionCheck();
		assertThat( check ).isNotNull();
		scope.inSession( session -> session.doWork( check ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void roundTripAndPredicates(SessionFactoryScope scope, MessageKeyWatcher bindLog) throws Exception {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, TEXT, BYTES ) );
			session.persist( new Secret( 2, TEXT, BYTES ) );
			session.persist( new Secret( 3, "", new byte[0] ) );
			session.persist( new Secret( 4, null, null ) );
			session.persist( new Secret( 5, TEXT.repeat( 40 ), BYTES ) );
		} );
		assertCiphertext( scope, 2 );
		scope.inTransaction( session -> {
			assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( TEXT );
			assertThat( session.find( Secret.class, 1 ).data ).isEqualTo( BYTES );
			if ( scope.getSessionFactory().getJdbcServices().getDialect() instanceof OracleDialect ) {
				assertThat( session.find( Secret.class, 3 ).text ).isNull();
				assertThat( session.find( Secret.class, 3 ).data ).isNull();
			}
			else {
				assertThat( session.find( Secret.class, 3 ).text ).isEmpty();
				assertThat( session.find( Secret.class, 3 ).data ).isEmpty();
			}
			assertThat( session.find( Secret.class, 4 ).text ).isNull();
			assertThat( session.find( Secret.class, 4 ).data ).isNull();
			assertThat( session.find( Secret.class, 5 ).text ).isEqualTo( TEXT.repeat( 40 ) );
			assertThat( session.createQuery( "from Secret where text=:text order by id", Secret.class )
					.setParameter( "text", TEXT ).getResultList() ).hasSize( 2 );
			assertThat( session.createQuery( "select length(text) from Secret where id=1", Integer.class )
					.getSingleResult() ).isGreaterThan( 0 );
			assertThat( session.createQuery( "select s.t from (select text as t from Secret where id=1) s", String.class )
					.getSingleResult() ).isEqualTo( TEXT );
			session.find( Secret.class, 1 ).text = "changed";
		} );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "changed" ) );
		assertThat( bindLog.wasTriggered() ).isTrue();
		final var encryptionKey = EncryptionTestSupport.encryptionKey( "encrypted_secret.secret_text" );
		final var base64Key = Base64.getEncoder().encodeToString( encryptionKey );
		assertThat( bindLog.getTriggeredMessages() ).allSatisfy( message -> assertThat( message )
				.doesNotContain(
						KEY,
						Arrays.toString( Base64.getDecoder().decode( KEY ) ),
						"0123456789abcdef0123456789abcdef",
						base64Key,
						Arrays.toString( encryptionKey )
				) );
		assertThat( scope.getCollectingStatementInspector().getSqlQueries() )
				.allSatisfy( sql -> assertThat( sql ).doesNotContain( KEY, base64Key, "{hibernate-encrypted}" ) );
		assertThat( scope.getSessionFactory().getProperties() ).doesNotContainValue( KEY );
	}

	@Test
	void groupedQueries(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, "secret", BYTES ) );
			session.persist( new Secret( 2, "secret", BYTES ) );
		} );
		scope.inTransaction( session -> {
			final var grouped = session.createQuery(
					"select text, count(*) from Secret group by text having text=:text order by text", Object[].class )
					.setParameter( "text", "secret" ).getSingleResult();
			assertThat( grouped ).containsExactly( "secret", 2L );
			assertThat( session.createQuery(
					"select upper(text), count(*) from Secret group by text", Object[].class ).getSingleResult() )
					.containsExactly( "SECRET", 2L );
			final var binaryGroup = session.createQuery(
					"select text, data, count(*) from Secret group by text, data having data=:data", Object[].class )
					.setParameter( "data", BYTES ).getSingleResult();
			assertThat( binaryGroup[0] ).isEqualTo( "secret" );
			assertThat( (byte[]) binaryGroup[1] ).isEqualTo( BYTES );
			assertThat( binaryGroup[2] ).isEqualTo( 2L );
			assertThat( session.createQuery(
					"select count(*) from Secret group by text having text=:text", Long.class )
					.setParameter( "text", "secret" ).getSingleResult() ).isEqualTo( 2L );
			assertThat( session.createQuery(
					"select text, count(*) from Secret where text=:text and id<2 group by text", Object[].class )
					.setParameter( "text", "secret" ).getSingleResult() ).containsExactly( "secret", 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFunctionalDependencyAnalysis.class)
	void primaryKeyGrouping(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Secret( 1, "secret", BYTES ) ) );
		scope.inTransaction( session -> {
			for ( String grouping : new String[] { "id", "id,text" } ) {
				final var result = session.createQuery(
						"select text, data from Secret group by " + grouping, Object[].class ).getSingleResult();
				assertThat( result[0] ).isEqualTo( "secret" );
				assertThat( (byte[]) result[1] ).isEqualTo( BYTES );
			}
		} );
	}

	@Test
	void distinctOrderingAndSubqueryScopes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, "secret", BYTES ) );
			session.persist( new Secret( 2, "secret", BYTES ) );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createQuery( "select distinct text from Secret order by text", String.class )
					.setMaxResults( 1 ).getResultList() ).containsExactly( "secret" );
			assertThat( session.createQuery(
					"select s.t from (select text as t, count(*) as n from Secret group by text) s where s.n>1 order by s.t",
					String.class ).getResultList() ).containsExactly( "secret" );
			assertThat( session.createQuery(
					"select s.text, count(*) from Secret s join Secret t on s.text=t.text group by s.text", Object[].class )
					.getSingleResult() ).containsExactly( "secret", 4L );
			assertThat( session.createQuery(
					"select s.text, (select count(*) from Secret t where t.text=s.text) from Secret s group by s.text",
					Object[].class ).getSingleResult() ).containsExactly( "secret", 2L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void bulkMutations(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, "before", BYTES ) );
			session.persist( new Secret( 2, "before", BYTES ) );
		} );
		scope.inTransaction( session -> assertThat( session.createMutationQuery( "update Secret set text=:text" )
				.setParameter( "text", TEXT ).executeUpdate() ).isEqualTo( 2 ) );
		assertCiphertext( scope, 2 );
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery( "insert into Secret (id,text,data) select id+10,text,data from Secret" )
					.executeUpdate() ).isEqualTo( 2 );
			assertThat( session.createMutationQuery( "insert into Secret (id,text) values (30,:text)" )
					.setParameter( "text", TEXT ).executeUpdate() ).isEqualTo( 1 );
		} );
		scope.inTransaction( session -> {
			// A scalar subquery must not cache one ciphertext for both source rows.
			final var ciphertexts = session.createNativeQuery(
					"select secret_text from encrypted_secret where id in (1,2,11,12,30)",
					byte[].class
			).getResultList();
			assertThat( ciphertexts.stream().map( ByteBuffer::wrap ) ).hasSize( 5 ).doesNotHaveDuplicates();
			assertThat( session.find( Secret.class, 11 ).text ).isEqualTo( TEXT );
			assertThat( session.find( Secret.class, 11 ).data ).isEqualTo( BYTES );
			assertThat( session.find( Secret.class, 30 ).text ).isEqualTo( TEXT );
			assertThat( session.createQuery( "select text from Secret", String.class ).getResultList() )
					.hasSize( 5 ).containsOnly( TEXT );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void insertSelectWithConstantPlaintext(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, null, null ) );
			session.persist( new Secret( 2, null, null ) );
		} );
		// Only the id varies across the source rows. Both plaintexts are parameters.
		// They must survive any casts in the derived table without truncation.
		final var text = TEXT.repeat( 24 );
		final var data = Arrays.copyOf( BYTES, 320 );
		data[319] = 42;
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into Secret (id,text,data) select id+10,:text,:data from Secret"
		).setParameter( "text", text ).setParameter( "data", data ).executeUpdate() ).isEqualTo( 2 ) );
		scope.inTransaction( session -> {
			for ( var column : List.of( "secret_text", "secret_data" ) ) {
				final var ciphertexts = session.createNativeQuery(
						"select " + column + " from encrypted_secret where id > 10",
						byte[].class
				).getResultList();
				assertThat( ciphertexts ).hasSize( 2 );
				assertThat( ciphertexts.get( 0 ) ).isNotEqualTo( ciphertexts.get( 1 ) );
			}
			assertThat( session.createQuery( "from Secret where id > 10", Secret.class ).getResultList() )
					.hasSize( 2 ).allSatisfy( secret -> {
						assertThat( secret.text ).isEqualTo( text );
						assertThat( secret.data ).isEqualTo( data );
					} );
		} );
	}

	@Test
	void statelessWrites(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( new Secret( 1, TEXT, BYTES ) ) );
		scope.inStatelessTransaction( session -> {
			final var secret = session.get( Secret.class, 1 );
			assertThat( secret.text ).isEqualTo( TEXT );
			secret.text = "stateless";
			session.update( secret );
		} );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "stateless" ) );
	}

	@Test
	void statelessUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.upsert( new Secret( 1, TEXT, BYTES ) ) );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( TEXT ) );
		scope.inStatelessTransaction( session -> session.upsert( new Secret( 1, "upserted", BYTES ) ) );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "upserted" ) );
	}

	@Test
	void insertDistinctPlaintext(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, TEXT, BYTES ) );
			session.persist( new Secret( 2, TEXT, BYTES ) );
		} );
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into Secret (id,text) select distinct 10,text from Secret" ).executeUpdate() ).isEqualTo( 1 ) );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 10 ).text ).isEqualTo( TEXT ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
	void identityAndSecondaryTable(SessionFactoryScope scope) {
		final var secret = new GeneratedSecret();
		secret.text = TEXT;
		secret.extra = "first";
		scope.inTransaction( session -> session.persist( secret ) );
		assertThat( secret.id ).isNotNull();
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.text ).isEqualTo( TEXT );
			assertThat( loaded.extra ).isEqualTo( "first" );
			loaded.extra = "second";
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.extra ).isEqualTo( "second" );
			loaded.extra = null;
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.extra ).isNull();
			loaded.extra = TEXT;
		} );
		scope.inTransaction( session -> assertThat( session.find( GeneratedSecret.class, secret.id ).extra ).isEqualTo( TEXT ) );
	}

	@Entity(name = "GeneratedSecret")
	@Table(name = "encrypted_generated")
	@SecondaryTable(name = "encrypted_extra")
	public static class GeneratedSecret {
		@Id
		@GeneratedValue(strategy = IDENTITY)
		Integer id;
		@Encrypted
		String text;
		@Encrypted
		@Column(table = "encrypted_extra")
		String extra;
	}

	private void assertCiphertext(SessionFactoryScope scope, int count) {
		final List<byte[]> ciphertext = scope.fromTransaction( session -> session.doReturningWork( connection -> {
			final List<byte[]> result = new ArrayList<>();
			try ( var statement = connection.createStatement();
					var rows = statement.executeQuery( "select secret_text from encrypted_secret where id<=2 order by id" ) ) {
				while ( rows.next() ) {
					result.add( rows.getBytes( 1 ) );
				}
			}
			return result;
		} ) );
		assertThat( ciphertext ).hasSize( count );
		assertThat( Arrays.equals( ciphertext.get( 0 ), ciphertext.get( 1 ) ) ).isFalse();
		// Randomizing only a prefix must not disguise deterministic encryption
		// of the actual value (for example, accidentally using MySQL's ECB mode).
		assertThat( Arrays.copyOfRange( ciphertext.get( 0 ), 18, ciphertext.get( 0 ).length ) )
				.isNotEqualTo( Arrays.copyOfRange( ciphertext.get( 1 ), 18, ciphertext.get( 1 ).length ) );
		assertThat( ciphertext ).allSatisfy( value -> {
			assertThat( value ).isNotEqualTo( TEXT.getBytes( StandardCharsets.UTF_8 ) );
			assertThat( value.length ).isGreaterThan( 16 );
		} );
	}

	@DynamicUpdate
	@OptimisticLocking(type = DIRTY)
	@Entity(name = "Secret")
	@Table(name = "encrypted_secret")
	public static class Secret {
		@Id
		int id;
		@Encrypted
		@Column(name = "secret_text")
		String text;
		@Encrypted(context = "Secret.données")
		@Column(name = "secret_data")
		byte[] data;

		Secret() {
		}

		Secret(int id, String text, byte[] data) {
			this.id = id;
			this.text = text;
			this.data = data;
		}
	}
}
