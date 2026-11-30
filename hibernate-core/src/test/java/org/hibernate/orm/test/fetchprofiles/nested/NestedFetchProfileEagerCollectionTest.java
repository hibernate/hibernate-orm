package org.hibernate.orm.test.fetchprofiles.nested;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import org.hibernate.FetchMethod;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = NestedFetchProfileEagerCollectionTest.Owner.class)
@SessionFactory(useCollectingStatementInspector = true)
class NestedFetchProfileEagerCollectionTest {

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1L;
			owner.tags.addAll( List.of( "one", "two" ) );
			session.persist( owner );
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void nestedProfileOverridesMapping(boolean query, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager-tags-nested" );
			final var owner = query
					? session.createSelectionQuery( "from NestedProfileEagerOwner", Owner.class ).getSingleResult()
					: session.find( Owner.class, 1L );
			assertThat( owner.tags ).containsExactlyInAnyOrder( "one", "two" );
			final var inspector = scope.getCollectingStatementInspector();
			if ( scope.getSessionFactory().getJdbcServices().getDialect().supportsNestedCollectionFetch() ) {
				inspector.assertExecutedCount( 1 );
				assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "json" );
			}
			else {
				// An unsupported nested fetch falls back to a secondary select, not the mapped join.
				inspector.assertExecutedCount( 2 );
				assertThat( inspector.getSqlQueries() ).noneMatch( sql -> sql.contains( "json" ) );
			}
		} );
	}

	@Test
	void mappingStillJoinsWithoutProfile(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertJoined( session.find( Owner.class, 1L ), scope ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void joinProfileStillTakesPrecedence(boolean nestedFirst, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( nestedFirst ? "eager-tags-nested" : "eager-tags-joined" );
			session.enableFetchProfile( nestedFirst ? "eager-tags-joined" : "eager-tags-nested" );
			// The enabled profiles normally form a HashSet; exercise both iteration orders explicitly.
			session.getLoadQueryInfluencers().setEnabledFetchProfileNames( new LinkedHashSet<>(
					nestedFirst
							? List.of( "eager-tags-nested", "eager-tags-joined" )
							: List.of( "eager-tags-joined", "eager-tags-nested" )
			) );
			assertJoined( session.find( Owner.class, 1L ), scope );
		} );
	}

	@Test
	void explicitFetchJoinStillTakesPrecedence(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager-tags-nested" );
			assertJoined( session.createSelectionQuery(
					"from NestedProfileEagerOwner o join fetch o.tags", Owner.class
			).getSingleResult(), scope );
		} );
	}

	@Test
	void entityGraphStillTakesPrecedence(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "eager-tags-nested" );
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "tags" ).addOption( FetchMethod.JOIN );
			assertJoined( session.find( graph, 1L ), scope );
		} );
	}

	private static void assertJoined(Owner owner, SessionFactoryScope scope) {
		assertThat( owner.tags ).containsExactlyInAnyOrder( "one", "two" );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.assertExecutedCount( 1 );
		assertThat( inspector.getSqlQueries().get( 0 ) ).contains( " join " ).doesNotContain( "json" );
	}

	@Entity(name = "NestedProfileEagerOwner")
	@FetchProfile(name = "eager-tags-nested", fetchOverrides = @FetchProfile.FetchOverride(
			entity = Owner.class, association = "tags", mode = FetchMode.NESTED))
	@FetchProfile(name = "eager-tags-joined", fetchOverrides = @FetchProfile.FetchOverride(
			entity = Owner.class, association = "tags", mode = FetchMode.JOIN))
	static class Owner {
		@Id
		Long id;
		@ElementCollection(fetch = FetchType.EAGER)
		List<String> tags = new ArrayList<>();
	}
}
