package org.hibernate.orm.test.join;

import org.hibernate.testing.orm.domain.gambit.EmbeddedIdEntity;
import org.hibernate.testing.orm.domain.gambit.EmbeddedIdEntity.EmbeddedIdEntityId;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = EmbeddedIdEntity.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
class CompositeIdFullJoinTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( item( 1, "A", "shared" ) );
			session.persist( item( 1, "B", "shared" ) );
			session.persist( item( 2, "A", null ) );
		} );
	}

	private static EmbeddedIdEntity item(int number, String code, String data) {
		final var item = new EmbeddedIdEntity();
		item.setId( new EmbeddedIdEntityId( number, code ) );
		item.setData( data );
		return item;
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = {
			"a.id = b.id",
			"b.id.value2 = a.id.value2 and a.id.value1 = b.id.value1",
			"abs(a.id.value1) = b.id.value1 and a.id.value2 = b.id.value2"
	})
	void bothIdentifierColumnsParticipateInMatching(String predicate, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select a.id.value1, a.id.value2, b.id.value1, b.id.value2
					from EmbeddedIdEntity a full join EmbeddedIdEntity b on (%s) and a.id.value2 = 'A'
					""".formatted( predicate );
			assertThat( session.createQuery( hql, Object[].class ).list() ).containsExactlyInAnyOrder(
					new Object[] { 1, "A", 1, "A" },
					new Object[] { 2, "A", 2, "A" },
					new Object[] { 1, "B", null, null },
					new Object[] { null, null, 1, "B" }
			);
		} );
	}

	@ParameterizedTest
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	@ValueSource(strings = { "a.data = b.data", "b.data = a.data", "upper(a.data) = upper(b.data)" })
	void nullableBusinessKeyPreservesEveryPair(String predicate, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = "from EmbeddedIdEntity a full join EmbeddedIdEntity b on " + predicate;
			// The two equal keys produce four pairs. Neither null key matches the other.
			assertThat( session.createQuery( "select a.id.value2, b.id.value2 " + hql, Object[].class ).list() )
					.containsExactlyInAnyOrder(
							new Object[] { "A", "A" },
							new Object[] { "A", "B" },
							new Object[] { "B", "A" },
							new Object[] { "B", "B" },
							new Object[] { "A", null },
							new Object[] { null, "A" }
					);
			assertThat( session.createQuery( "select a.data, b.data " + hql, Object[].class ).list() )
					.containsExactlyInAnyOrder(
							new Object[] { "shared", "shared" },
							new Object[] { "shared", "shared" },
							new Object[] { "shared", "shared" },
							new Object[] { "shared", "shared" },
							new Object[] { null, null },
							new Object[] { null, null }
					);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21550")
	void nullSafeComparisonMatchesNullKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var hql = """
					select a.id.value1, b.id.value1
					from EmbeddedIdEntity a full join EmbeddedIdEntity b
						on a.id.value1 = b.id.value1 and a.data is not distinct from b.data
					""";
			assertThat( session.createQuery( hql, Object[].class ).list() ).containsExactlyInAnyOrder(
					new Object[] { 1, 1 },
					new Object[] { 1, 1 },
					new Object[] { 1, 1 },
					new Object[] { 1, 1 },
					new Object[] { 2, 2 }
			);
		} );
	}
}
