package org.hibernate.orm.test.mapping.embeddable;

import java.util.regex.Pattern;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Verify aggregate parameters with Oracle's fallback codec and positional markers.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
@SessionFactory(useCollectingStatementObserver = true)
@ServiceRegistry(settings = {
		@Setting(name = DialectSpecificSettings.ORACLE_OSON_DISABLED, value = "true"),
		@Setting(name = AvailableSettings.DIALECT_NATIVE_PARAM_MARKERS, value = "false"),
		@Setting(name = AvailableSettings.IN_CLAUSE_PARAMETER_PADDING, value = "true")
})
class OracleUtf8AggregateParameterBindingTest extends AggregateParameterBindingTest {
	// Serializes to more than 32767 bytes, the maximum size of a byte bind which is not a direct column value
	private static final String LARGE = "x".repeat( 40000 );

	private static final Pattern BARE_INSERT_MARKERS = Pattern.compile( "values \\(\\?(,\\?)*\\)" );
	private static final Pattern WRAPPED_ASSIGNMENT = Pattern.compile( "=[^?,]" );

	/// Aggregate columns of entity mutations are rendered as bare parameter markers,
	/// which makes them direct column values that can be bound as bytes of any size.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
	void entityMutationsRenderBareMarkers(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> {
			final var holder = new Holder();
			holder.id = 3;
			holder.aggregate = address( LARGE, 123 );
			holder.details = new Details();
			holder.details.label = "Label";
			holder.details.nested = address( LARGE, 123 );
			session.persist( holder );
		} );
		assertThat( observer.getSqlQueries() ).hasSize( 1 );
		assertThat( observer.getSqlQueries().get( 0 ) )
				.startsWith( "insert into aggregate_parameter_holder " )
				.containsPattern( BARE_INSERT_MARKERS );

		observer.clear();
		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 3L );
			holder.aggregate = address( LARGE, 456 );
			holder.details.nested = address( LARGE, 456 );
		} );
		final var update = observer.getSqlQueries().get( observer.getSqlQueries().size() - 1 );
		assertThat( update ).startsWith( "update aggregate_parameter_holder " );
		assertThat( update.substring( update.indexOf( " set " ), update.indexOf( " where " ) ) )
				.doesNotContainPattern( WRAPPED_ASSIGNMENT );

		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 3L );
			assertEquals( LARGE, holder.aggregate.street );
			assertEquals( 456, holder.aggregate.zip );
			assertEquals( LARGE, holder.details.nested.street );
			assertEquals( 456, holder.details.nested.zip );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
	void largeAggregateAssignment(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery(
				"update AggregateParameterHolder h set h.aggregate=:value where h.id=1" )
				.setParameter( "value", address( LARGE, 456 ) ).executeUpdate() ) );
		scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery(
				"update AggregateParameterHolder h set h.details.nested=:value where h.id=1" )
				.setParameter( "value", address( LARGE, 789 ) ).executeUpdate() ) );
		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 1L );
			assertEquals( LARGE, holder.aggregate.street );
			assertEquals( 456, holder.aggregate.zip );
			assertEquals( "Label", holder.details.label );
			assertEquals( LARGE, holder.details.nested.street );
			assertEquals( 789, holder.details.nested.zip );
		} );
	}

	/// The same parameter is a direct column value in the assignment, but not in the restriction.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
	void largeReusedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Holder.class, 1L ).aggregate = address( LARGE, 123 ) );
		for ( var hql : new String[] {
				"update AggregateParameterHolder h set h.aggregate=:value where h.aggregate=:value",
				"update AggregateParameterHolder h set h.details.nested=:value where h.aggregate=:value"
		} ) {
			scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery( hql )
					.setParameter( "value", address( LARGE, 123 ) ).executeUpdate() ) );
		}
		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 1L );
			assertEquals( LARGE, holder.aggregate.street );
			assertEquals( LARGE, holder.details.nested.street );
			assertEquals( 1, session.createQuery(
					"from AggregateParameterHolder h where h.aggregate=:value and h.details.nested=:value", Holder.class )
					.setParameter( "value", address( LARGE, 123 ) ).getResultList().size() );
		} );
	}
}
