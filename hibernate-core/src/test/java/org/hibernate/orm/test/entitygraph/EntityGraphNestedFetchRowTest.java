package org.hibernate.orm.test.entitygraph;

import java.io.Serializable;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.FetchMethod;
import org.hibernate.Hibernate;
import org.hibernate.annotations.ConcreteProxy;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.RowId;
import org.hibernate.annotations.Type;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.usertype.UserType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values of a nested row are exactly the values the initializers of the element read,
 * and are read with the semantics of the JDBC extraction of their types.
 * Every case runs with {@code BY_ID} as the reference.
 */
@DomainModel(annotatedClasses = {
		EntityGraphNestedFetchRowTest.Owner.class,
		EntityGraphNestedFetchRowTest.Child.class,
		EntityGraphNestedFetchRowTest.Item.class,
		EntityGraphNestedFetchRowTest.Target.class,
		EntityGraphNestedFetchRowTest.SubTarget.class,
		EntityGraphNestedFetchRowTest.OtherTarget.class
})
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
class EntityGraphNestedFetchRowTest {

	private static final LocalTime TIME = LocalTime.of( 12, 34, 56, 789_000_000 );

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var target = new SubTarget();
			target.id = 1L;
			session.persist( target );
			for ( long id = 1; id <= 2; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				owner.labels.add( "first" );
				owner.labels.add( "second" );
				session.persist( owner );
				final var child = new Child();
				child.id = id;
				child.owner = owner;
				// a valid discriminator of a sibling of the target
				child.kind = "other";
				child.target = target;
				child.flag = 1;
				child.time = TIME;
				child.tags.add( "tag " + id );
				session.persist( child );
				final var item = new Item();
				item.id = id;
				item.owner = owner;
				item.name = "item " + id;
				session.persist( item );
			}
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	private static void assertNestedSql(boolean expected, SessionFactoryScope scope) {
		final boolean nested = scope.getCollectingStatementInspector().getSqlQueries().stream()
				.anyMatch( sql -> sql.contains( "json" ) );
		assertThat( nested ).isEqualTo( expected );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void concreteProxyOfElement(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "children" ).addOption( method );
			final var owner = session.find( graph, 1L );
			assertNestedSql( method == FetchMethod.NESTED, scope );
			final var child = owner.children.iterator().next();
			// the discriminator of the target is read from the table of the target, joined in the subquery
			assertThat( Hibernate.isInitialized( child.target ) ).isFalse();
			assertThat( child.target ).isInstanceOf( SubTarget.class );
			assertThat( child.kind ).isEqualTo( "other" );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void columnMappedTwice(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "children" ).addOption( method );
			final var child = session.find( graph, 1L ).children.iterator().next();
			assertNestedSql( method == FetchMethod.NESTED, scope );
			assertThat( child.flag ).isEqualTo( 1 );
			assertThat( child.active ).isTrue();
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void fractionalSecondsOfTime(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "children" ).addOption( method );
			final var child = session.find( graph, 1L ).children.iterator().next();
			assertNestedSql( method == FetchMethod.NESTED, scope );
			assertThat( child.time ).isEqualTo( TIME );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void rowIdOfElement(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "items" ).addOption( method );
			final var owner = session.find( graph, 1L );
			// a row id is read as an Object, the elements are fetched by a select if the dialect has one
			assertThat( owner.items ).extracting( item -> item.name ).containsExactly( "item 1" );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void userTypeIsFetchedBySelect(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "labels" ).addOption( method );
			final var owner = session.find( graph, 1L );
			// the UserType has its own extraction, which can't be applied to a JSON value
			assertNestedSql( false, scope );
			assertThat( owner.labels ).containsExactlyInAnyOrder( "first", "second" );
		} );
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void subselectFetchOfElementsOfSeveralOwners(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "children" ).addOption( method );
			final var owners = session.createSelectionQuery( "from NROwner order by id", graph ).getResultList();
			assertThat( owners ).hasSize( 2 );
			for ( var owner : owners ) {
				assertThat( owner.children ).hasSize( 1 );
				final var child = owner.children.iterator().next();
				assertThat( child.tags ).containsExactly( "tag " + child.id );
			}
		} );
	}

	@Test
	void collectionOfManagedOwnerIsReadFromTheAggregate(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			final var owner = session.find( Owner.class, 1L );
			assertThat( Hibernate.isInitialized( owner.children ) ).isFalse();
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "children" ).addOption( FetchMethod.NESTED );
			assertThat( session.createSelectionQuery( "from NROwner where id = 1", graph ).getSingleResult() )
					.isSameAs( owner );
			inspector.assertExecutedCount( 2 );
			assertThat( Hibernate.isInitialized( owner.children ) ).isTrue();
			assertThat( owner.children ).extracting( child -> child.id ).containsExactly( 1L );
			inspector.assertExecutedCount( 2 );
		} );
	}

	@Entity(name = "NROwner")
	static class Owner {
		@Id
		Long id;
		@OneToMany(mappedBy = "owner")
		Set<Child> children = new HashSet<>();
		@OneToMany(mappedBy = "owner")
		Set<Item> items = new HashSet<>();
		@ElementCollection
		@Type(PrefixedStringType.class)
		Set<String> labels = new HashSet<>();
	}

	@Entity(name = "NRChild")
	static class Child {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Owner owner;
		String kind;
		@ManyToOne(fetch = FetchType.LAZY)
		Target target;
		Integer flag;
		@Column(name = "flag", insertable = false, updatable = false)
		@JdbcTypeCode(SqlTypes.INTEGER)
		Boolean active;
		@JdbcTypeCode(SqlTypes.TIME)
		@Column(secondPrecision = 3)
		LocalTime time;
		@ElementCollection
		@Fetch(FetchMode.SUBSELECT)
		Set<String> tags = new HashSet<>();
	}

	@Entity(name = "NRItem")
	@RowId
	static class Item {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Owner owner;
		String name;
	}

	@Entity(name = "NRTarget")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorColumn(name = "kind")
	@ConcreteProxy
	static class Target {
		@Id
		Long id;
	}

	@Entity(name = "NRSubTarget")
	@DiscriminatorValue("sub")
	static class SubTarget extends Target {
	}

	@Entity(name = "NROtherTarget")
	@DiscriminatorValue("other")
	static class OtherTarget extends Target {
	}

	/**
	 * Stores a string with a prefix, which is removed when it is read.
	 */
	public static class PrefixedStringType implements UserType<String> {
		private static final String PREFIX = "label:";

		@Override
		public int getSqlType() {
			return Types.VARCHAR;
		}

		@Override
		public Class<String> returnedClass() {
			return String.class;
		}

		@Override
		public boolean equals(String x, String y) {
			return Objects.equals( x, y );
		}

		@Override
		public int hashCode(String x) {
			return Objects.hashCode( x );
		}

		@Override
		public String nullSafeGet(ResultSet rs, int position, WrapperOptions options)
				throws SQLException {
			final String value = rs.getString( position );
			return value == null ? null : value.substring( PREFIX.length() );
		}

		@Override
		public void nullSafeSet(PreparedStatement st, String value, int index, WrapperOptions options)
				throws SQLException {
			if ( value == null ) {
				st.setNull( index, Types.VARCHAR );
			}
			else {
				st.setString( index, PREFIX + value );
			}
		}

		@Override
		public String deepCopy(String value) {
			return value;
		}

		@Override
		public boolean isMutable() {
			return false;
		}

		@Override
		public Serializable disassemble(String value) {
			return value;
		}

		@Override
		public String assemble(Serializable cached, Object owner) {
			return (String) cached;
		}
	}
}
