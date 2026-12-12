package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@RequiresDialect(CockroachDialect.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY, value = "cte")
})
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@DomainModel(annotatedClasses = EncryptedBulkInsertTest.BulkSecret.class)
@SessionFactory
class EncryptedCteMutationTest {
	@BeforeAll
	void setup(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < 2; i++ ) {
				final var secret = new EncryptedBulkInsertTest.BulkSecret();
				secret.text = "before";
				session.persist( secret );
			}
		} );
	}

	@AfterAll
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void updateWithSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update BulkSecret set text = :text"
		).setParameter( "text", "after" ).executeUpdate() ).isEqualTo( 2 ) );
		scope.inSession( session -> {
			assertThat( session.createSelectionQuery( "select text from BulkSecret", String.class ).getResultList() )
					.containsExactly( "after", "after" );
			final var ciphertext = session.createNativeQuery( "select text from encrypted_bulk", byte[].class )
					.getResultList();
			assertThat( ciphertext ).hasSize( 2 );
			assertThat( ciphertext.get( 0 ) ).isNotEqualTo( ciphertext.get( 1 ) );
		} );
	}
}
