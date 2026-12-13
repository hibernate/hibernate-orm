package org.hibernate.orm.test.jpa.query;

import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Tuple;

import org.hibernate.Session;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.query.sqm.AliasCollisionException;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-21322")
class MixedCaseTupleAliasTest {
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void preservesDeclaredTupleAlias(boolean strict) {
		inSession( strict, session -> {
			final var tuple = session.createQuery(
					"select count(e) as entryCount, count(e.id) as ids from AliasEntry e", Tuple.class )
					.getSingleResult();
			assertThat( tuple.get( 0 ) ).isEqualTo( 0L );
			assertThat( tuple.get( "ids", Long.class ) ).isEqualTo( 0L );
			assertThat( tuple.get( "entryCount", Long.class ) ).isEqualTo( 0L );
			assertThat( tuple.getElements().get( 0 ).getAlias() ).isEqualTo( "entryCount" );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void resolvesOrderByAlias(boolean strict) {
		inSession( strict, session -> {
			for ( String alias : strict ? new String[] { "entryCount", "ENTRYCOUNT", "entrycount" }
					: new String[] { "entryCount" } ) {
				final var tuple = session.createQuery(
						"select count(e) as entryCount from AliasEntry e order by " + alias, Tuple.class )
						.getSingleResult();
				assertThat( tuple.get( "entryCount" ) ).isEqualTo( 0L );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void respectsAliasCollisionRules(boolean strict) {
		inSession( strict, session -> {
			final String hql = "select count(e) as entryCount, count(e.id) as ENTRYCOUNT from AliasEntry e";
			if ( strict ) {
				assertThat( assertThrows( IllegalArgumentException.class,
						() -> session.createQuery( hql, Tuple.class ) ).getCause() )
						.isInstanceOf( AliasCollisionException.class );
			}
			else {
				final var tuple = session.createQuery( hql, Tuple.class ).getSingleResult();
				assertThat( tuple.get( "entryCount" ) ).isEqualTo( 0L );
				assertThat( tuple.get( "ENTRYCOUNT" ) ).isEqualTo( 0L );
			}
		} );
	}

	private void inSession(boolean strict, Consumer<Session> action) {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.JPA_QUERY_COMPLIANCE, strict )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build();
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( registry, AliasEntry.class ) );
				var session = factory.openSession() ) {
			action.accept( session );
		}
	}

	@Entity(name = "AliasEntry")
	static class AliasEntry {
		@Id
		long id;
	}
}
