package org.hibernate.temporal;

import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.MutationSyntaxCapability;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = {
		AbstractTemporalBulkMutationTest.Thing.class,
		AbstractTemporalBulkMutationTest.Book.class,
		AbstractTemporalBulkMutationTest.Holder.class,
		AbstractTemporalBulkMutationTest.Animal.class,
		AbstractTemporalBulkMutationTest.Dog.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"))
class TemporalBulkMutationHistoryTest extends AbstractTemporalBulkMutationTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void refreshAndReplaceRevisions(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var refresh = session.createMutationQuery( "update Thing set note = 'changed'" );
			final var replace = session.createMutationQuery( "update Thing set name = 'new' where id = 1" );
			assertEquals( 2, refresh.executeUpdate() );
			assertEquals( 1, replace.executeUpdate() );
			observer.clear();
		} );

		// Refresh only the revisions still open after closing the old ones,
		// before copying the new revisions from the current table.
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		if ( new DialectFeatureChecks.SupportsCombinedMutations().apply( dialect ) ) {
			observer.assertQueries()
					.filteredOn( sql -> sql.contains( "update " ) || sql.contains( "insert " ) )
					.singleElement().asString().startsWith( "with " )
					.containsIgnoringCase( "superseded" )
					.containsIgnoringCase( "note" )
					.containsIgnoringCase( "insert into Thing_history" );
		}
		else {
			final var syntax = dialect.getMutationSyntaxSupport();
			observer.assertQueries()
					.filteredOn( sql -> sql.startsWith( "update " ) || sql.startsWith( "insert " ) )
					.satisfiesExactly(
							sql -> assertThat( sql ).startsWith( "update " ).containsIgnoringCase( "superseded" ),
							sql -> {
								assertThat( sql ).startsWith( "update " ).containsIgnoringCase( "note" );
								if ( syntax.supports( MutationKind.UPDATE, MutationSyntaxCapability.FROM_CLAUSE ) ) {
									assertThat( sql ).doesNotContainIgnoringCase( "=(select " );
								}
							},
							sql -> assertThat( sql ).startsWith( "insert " )
					);
		}

		scope.inSession( session -> {
			final var rows = session.createNativeQuery(
					"select name, note from Thing_history order by id, effective",
					Object[].class
			).getResultList();
			assertThat( rows ).containsExactly(
					new Object[] { "a", "n" },
					new Object[] { "new", "changed" },
					new Object[] { "b", "changed" }
			);
		} );
	}
}
