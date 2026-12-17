package org.hibernate.orm.test.entitygraph;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import org.hibernate.FetchMethod;
import org.hibernate.Session;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks {@link FetchMethod#NESTED} with collections mapped with a join table:
 * many-to-many associations, and a one-to-many association without a join column,
 * comparing with {@link FetchMethod#BY_ID}.
 */
@DomainModel(
		annotatedClasses = {
				EntityGraphNestedFetchJoinTableTest.Role.class,
				EntityGraphNestedFetchJoinTableTest.Permission.class,
				EntityGraphNestedFetchJoinTableTest.Note.class
		}
)
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
@JiraKey("HHH-21337")
class EntityGraphNestedFetchJoinTableTest {

	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var read = permission( 1L, "read" );
			final var write = permission( 2L, "write" );
			final var delete = permission( 3L, "delete" );
			session.persist( read );
			session.persist( write );
			session.persist( delete );

			final var user = new Role();
			user.id = 1L;
			user.permissions.add( read );
			user.rankedPermissions.addAll( List.of( write, read ) );
			user.sortedPermissions.addAll( List.of( read, write ) );
			user.notes.add( note( 1L, "first" ) );
			session.persist( user );

			final var admin = new Role();
			admin.id = 2L;
			admin.permissions.addAll( List.of( read, write, delete ) );
			admin.rankedPermissions.addAll( List.of( delete, read ) );
			admin.sortedPermissions.addAll( List.of( read, write, delete ) );
			admin.notes.addAll( List.of( note( 2L, "second" ), note( 3L, "third" ) ) );
			admin.notes.forEach( session::persist );
			user.notes.forEach( session::persist );
			session.persist( admin );
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	private static Permission permission(Long id, String name) {
		final var permission = new Permission();
		permission.id = id;
		permission.name = name;
		return permission;
	}

	private static Note note(Long id, String text) {
		final var note = new Note();
		note.id = id;
		note.text = text;
		return note;
	}

	private static List<Role> roles(Session session, String attribute, FetchMethod method, SessionFactoryScope scope) {
		final var graph = session.createEntityGraph( Role.class );
		graph.addAttributeNode( attribute ).addOption( method );
		final var roles = session.createSelectionQuery( "from NjtRole r order by r.id", graph ).getResultList();
		final boolean nested = scope.getCollectingStatementInspector().getSqlQueries().stream()
				.anyMatch( sql -> sql.contains( "json" ) );
		assertThat( nested ).isEqualTo( method == FetchMethod.NESTED );
		assertThat( roles ).hasSize( 2 );
		return roles;
	}

	private static void assertSingleStatement(FetchMethod method, SessionFactoryScope scope) {
		if ( method == FetchMethod.NESTED ) {
			scope.getCollectingStatementInspector().assertExecutedCount( 1 );
		}
	}

	@Test
	void manyToMany_BY_ID(SessionFactoryScope scope) {
		manyToMany( FetchMethod.BY_ID, scope );
	}

	@Test
	void manyToMany_NESTED(SessionFactoryScope scope) {
		manyToMany( FetchMethod.NESTED, scope );
	}

	private void manyToMany(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var roles = roles( session, "permissions", method, scope );
			assertThat( roles.get( 0 ).permissions ).extracting( p -> p.name )
					.containsExactly( "read" );
			assertThat( roles.get( 1 ).permissions ).extracting( p -> p.name )
					.containsExactlyInAnyOrder( "read", "write", "delete" );
			// an element shared by several owners is a single instance
			assertThat( roles.get( 1 ).permissions ).contains( roles.get( 0 ).permissions.iterator().next() );
			assertSingleStatement( method, scope );
		} );
	}

	@Test
	void manyToManyWithOrderColumn_BY_ID(SessionFactoryScope scope) {
		manyToManyWithOrderColumn( FetchMethod.BY_ID, scope );
	}

	@Test
	void manyToManyWithOrderColumn_NESTED(SessionFactoryScope scope) {
		manyToManyWithOrderColumn( FetchMethod.NESTED, scope );
	}

	private void manyToManyWithOrderColumn(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var roles = roles( session, "rankedPermissions", method, scope );
			assertThat( roles.get( 0 ).rankedPermissions ).extracting( p -> p.name )
					.containsExactly( "write", "read" );
			assertThat( roles.get( 1 ).rankedPermissions ).extracting( p -> p.name )
					.containsExactly( "delete", "read" );
			assertSingleStatement( method, scope );
		} );
	}

	@Test
	void manyToManyWithOrderBy_BY_ID(SessionFactoryScope scope) {
		manyToManyWithOrderBy( FetchMethod.BY_ID, scope );
	}

	@Test
	void manyToManyWithOrderBy_NESTED(SessionFactoryScope scope) {
		manyToManyWithOrderBy( FetchMethod.NESTED, scope );
	}

	private void manyToManyWithOrderBy(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var roles = roles( session, "sortedPermissions", method, scope );
			assertThat( roles.get( 0 ).sortedPermissions ).extracting( p -> p.name )
					.containsExactly( "write", "read" );
			assertThat( roles.get( 1 ).sortedPermissions ).extracting( p -> p.name )
					.containsExactly( "write", "read", "delete" );
			assertSingleStatement( method, scope );
		} );
	}

	@Test
	void oneToManyWithJoinTable_BY_ID(SessionFactoryScope scope) {
		oneToManyWithJoinTable( FetchMethod.BY_ID, scope );
	}

	@Test
	void oneToManyWithJoinTable_NESTED(SessionFactoryScope scope) {
		oneToManyWithJoinTable( FetchMethod.NESTED, scope );
	}

	private void oneToManyWithJoinTable(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var roles = roles( session, "notes", method, scope );
			assertThat( roles.get( 0 ).notes ).extracting( n -> n.text )
					.containsExactly( "first" );
			assertThat( roles.get( 1 ).notes ).extracting( n -> n.text )
					.containsExactlyInAnyOrder( "second", "third" );
			assertSingleStatement( method, scope );
		} );
	}

	@Entity(name = "NjtRole")
	@Table(name = "njt_role")
	static class Role {
		@Id
		Long id;
		@ManyToMany
		@JoinTable(name = "njt_role_permission")
		Set<Permission> permissions = new HashSet<>();
		@ManyToMany
		@JoinTable(name = "njt_role_ranked_permission")
		@OrderColumn(name = "rank_index")
		List<Permission> rankedPermissions = new ArrayList<>();
		@ManyToMany
		@JoinTable(name = "njt_role_sorted_permission")
		@OrderBy("name desc")
		List<Permission> sortedPermissions = new ArrayList<>();
		@OneToMany
		@JoinTable(name = "njt_role_note")
		List<Note> notes = new ArrayList<>();
	}

	@Entity(name = "NjtPermission")
	@Table(name = "njt_permission")
	static class Permission {
		@Id
		Long id;
		String name;
	}

	@Entity(name = "NjtNote")
	@Table(name = "njt_note")
	static class Note {
		@Id
		Long id;
		String text;
	}
}
