package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.CascadeType.PERSIST;
import static jakarta.persistence.InheritanceType.JOINED;
import static jakarta.persistence.InheritanceType.TABLE_PER_CLASS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

class AuditOneToManyMembershipTest extends OneToManyMembership {
}

@ServiceRegistry(settings = @Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"))
class AuditOneToManyMembershipLegacyTest extends OneToManyMembership {
}

@AuditedTest
@DomainModel(annotatedClasses = {
		OneToManyMembership.Parent.class,
		OneToManyMembership.Item.class,
		OneToManyMembership.Book.class,
		OneToManyMembership.Disc.class,
		OneToManyMembership.Tag.class,
		OneToManyMembership.JoinedBase.class,
		OneToManyMembership.JoinedChild.class,
		OneToManyMembership.UnionBase.class,
		OneToManyMembership.UnionChild.class
})
@SessionFactory
abstract class OneToManyMembership {
	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void sharedForeignKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent( 1 );
			parent.books.add( new Book() );
			parent.discs.add( new Disc() );
			session.persist( parent );
		} );
		// The discriminator on the historical read could hide a spurious membership row.
		scope.inSession( session -> {
			assertThat( session.createNativeQuery( "select id from book_members", Integer.class ).getResultList() )
					.containsExactly( 1 );
			assertThat( session.createNativeQuery( "select id from disc_members", Integer.class ).getResultList() )
					.containsExactly( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void moveBetweenListsSharingForeignKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent( 1 );
			parent.activeTags.add( new Tag( 1, 0 ) );
			parent.retiredTags.add( new Tag( 2, 1 ) );
			session.persist( parent );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select id from active_tags", Integer.class ).getResultList() )
					.containsExactly( 1 );
			assertThat( session.createNativeQuery( "select id from retired_tags", Integer.class ).getResultList() )
					.containsExactly( 2 );
			final var parent = session.find( Parent.class, 1 );
			final var tag = parent.activeTags.remove( 0 );
			tag.retired = 1;
			parent.retiredTags.add( tag );
		} );
		scope.inTransaction( session -> {
			final var parent = session.find( Parent.class, 1 );
			final var tag = parent.retiredTags.remove( 1 );
			tag.retired = 0;
			parent.activeTags.add( tag );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			// Moving back may change only the tag if both positions are already stored.
			final var revisions = log.getChangesets( Tag.class, 1 );
			assertThat( revisions ).hasSize( 3 );
			final var original = log.find( Parent.class, 1, revisions.get( 0 ) );
			assertThat( original.activeTags ).extracting( tag -> tag.id ).containsExactly( 1 );
			assertThat( original.retiredTags ).extracting( tag -> tag.id ).containsExactly( 2 );
			final var retired = log.find( Parent.class, 1, revisions.get( 1 ) );
			assertThat( retired.activeTags ).isEmpty();
			assertThat( retired.retiredTags ).extracting( tag -> tag.id ).containsExactly( 2, 1 );
			final var restored = log.find( Parent.class, 1, revisions.get( 2 ) );
			assertThat( restored.activeTags ).extracting( tag -> tag.id ).containsExactly( 1 );
			assertThat( restored.retiredTags ).extracting( tag -> tag.id ).containsExactly( 2 );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	void deleteJoinedChild(boolean bulk, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent( 1 );
			parent.joined.add( new JoinedChild() );
			session.persist( parent );
		} );
		scope.inTransaction( session -> {
			if ( bulk ) {
				session.createMutationQuery( "delete from JoinedChild" ).executeUpdate();
			}
			else {
				session.remove( session.find( JoinedChild.class, 1 ) );
			}
		} );
		scope.inTransaction( session -> {
			final var other = new Parent( 2 );
			other.joined.add( new JoinedChild() );
			session.persist( other );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var revision = log.getChangesets( Parent.class, 2 ).get( 0 );
			assertThat( log.find( Parent.class, 1, revision ).joined ).isEmpty();
			assertThat( log.find( Parent.class, 2, revision ).joined ).hasSize( 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	void bulkDeleteChildren(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent( 1 );
			parent.books.add( new Book() );
			parent.discs.add( new Disc() );
			parent.children.add( new UnionChild() );
			session.persist( parent );
		} );
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from Book" ).executeUpdate();
			session.createMutationQuery( "delete from UnionChild" ).executeUpdate();
		} );
		scope.inTransaction( session -> {
			final var other = new Parent( 2 );
			other.books.add( new Book() );
			other.children.add( new UnionChild() );
			session.persist( other );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var revision = log.getChangesets( Parent.class, 2 ).get( 0 );
			final var parent = log.find( Parent.class, 1, revision );
			assertThat( parent.books ).isEmpty();
			assertThat( parent.discs ).hasSize( 1 );
			assertThat( parent.children ).isEmpty();
			final var other = log.find( Parent.class, 2, revision );
			assertThat( other.books ).hasSize( 1 );
			assertThat( other.children ).hasSize( 1 );
		}
	}

	@Audited
	@Entity(name = "MembershipParent")
	static class Parent {
		@Id int id;

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id")
		@OrderColumn(name = "book_position")
		@Audited.CollectionTable(name = "book_members")
		List<Book> books = new ArrayList<>();

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id")
		@OrderColumn(name = "disc_position")
		@Audited.CollectionTable(name = "disc_members")
		List<Disc> discs = new ArrayList<>();

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id")
		@OrderColumn(name = "active_position")
		@SQLRestriction("retired = 0")
		@Audited.CollectionTable(name = "active_tags")
		List<Tag> activeTags = new ArrayList<>();

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id")
		@OrderColumn(name = "retired_position")
		@SQLRestriction("retired = 1")
		@Audited.CollectionTable(name = "retired_tags")
		List<Tag> retiredTags = new ArrayList<>();

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id", nullable = false)
		List<JoinedChild> joined = new ArrayList<>();

		@OneToMany(cascade = PERSIST)
		@JoinColumn(name = "parent_id", nullable = false)
		List<UnionBase> children = new ArrayList<>();

		Parent() {
		}

		Parent(int id) {
			this.id = id;
		}
	}

	@Audited
	@Entity(name = "MembershipItem")
	abstract static class Item {
		@Id int id;
	}

	@Entity(name = "Book")
	static class Book extends Item {
		Book() {
			id = 1;
		}
	}

	@Entity(name = "Disc")
	static class Disc extends Item {
		Disc() {
			id = 2;
		}
	}

	@Audited
	@Entity(name = "MembershipTag")
	static class Tag {
		@Id int id;
		int retired;

		Tag() {
		}

		Tag(int id, int retired) {
			this.id = id;
			this.retired = retired;
		}
	}

	@Audited
	@Entity(name = "JoinedBase")
	@Inheritance(strategy = JOINED)
	abstract static class JoinedBase {
		@Id @Column(name = "root_id") int id = 1;
	}

	@Entity(name = "JoinedChild")
	@PrimaryKeyJoinColumn(name = "child_id")
	static class JoinedChild extends JoinedBase {
		String detail;
	}

	@Audited
	@Entity(name = "UnionBase")
	@Inheritance(strategy = TABLE_PER_CLASS)
	abstract static class UnionBase {
		@Id int id = 1;
	}

	@Entity(name = "UnionChild")
	static class UnionChild extends UnionBase {
	}
}
