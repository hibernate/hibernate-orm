package org.hibernate.orm.test.bulkid;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Vlad Mihalcea
 */
@SessionFactory(useCollectingStatementObserver = true)
public class DefaultMutationStrategyIdTest extends AbstractMutationStrategyIdTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCteInsertStrategy.class)
	void insertJoinedSubclassWithRenamedKey(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			// The same identifier is stored in Person.id and Engineer.person_id.
			observer.clear();
			assertThat( session.createMutationQuery(
					"insert into Engineer (id, name, employed, fellow) values (-1, 'first', true, false)"
			).executeUpdate() ).isOne();
			observer.assertQueries().hasSize( 1 );

			observer.clear();
			assertThat( session.createMutationQuery(
					"insert into Engineer (id, name, employed, fellow) select -2, 'second', true, true from Doctor where id = 1"
			).executeUpdate() ).isOne();
			observer.assertQueries().hasSize( 1 );
		} );
		scope.inSession( session -> assertThat( session.createSelectionQuery(
				"select name from Engineer where id < 0 order by id desc",
				String.class
		).getResultList() ).containsExactly( "first", "second" ) );
	}
}
