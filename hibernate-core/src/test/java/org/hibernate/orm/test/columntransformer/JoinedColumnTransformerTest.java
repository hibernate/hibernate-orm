package org.hibernate.orm.test.columntransformer;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read expression of a {@link ColumnTransformer} on a column of an
 * id must refer to the key column of a {@code JOINED} subclass table, when a
 * {@link PrimaryKeyJoinColumn} renames it.
 * <p>
 * The read expression also applies to the id restriction of {@code find()},
 * so the key passed to it holds the transformed value.
 */
@DomainModel(annotatedClasses = {
		JoinedColumnTransformerTest.Base.class,
		JoinedColumnTransformerTest.Sub.class,
		JoinedColumnTransformerTest.SimpleBase.class,
		JoinedColumnTransformerTest.SimpleSub.class,
		JoinedColumnTransformerTest.IdClassBase.class,
		JoinedColumnTransformerTest.IdClassSub.class
})
@SessionFactory
@JiraKey("HHH-20354")
public class JoinedColumnTransformerTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Sub( new PK( "a", 1 ), "name", "extra" ) );
			session.persist( new IdClassSub( "b", 2, "extra" ) );
			final var sub = new SimpleSub();
			sub.id = 3;
			sub.extra = "extra";
			session.persist( sub );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testQuery(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Sub sub = session.createSelectionQuery( "from Sub", Sub.class ).getSingleResult();
			assertThat( sub.id.code ).isEqualTo( "A" );
			assertThat( sub.extra ).isEqualTo( "extra" );
		} );
	}

	@Test
	public void testFind(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Sub sub = session.find( Sub.class, new PK( "A", 1 ) );
			assertThat( sub ).isNotNull();
			assertThat( sub.id.code ).isEqualTo( "A" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	public void testSimpleId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select sub_code from SimpleSub", Integer.class )
					.getSingleResult() ).isEqualTo( 13 );
			final var sub = session.find( SimpleSub.class, 3 );
			assertThat( sub.id ).isEqualTo( 3 );
			assertThat( sub.extra ).isEqualTo( "extra" );
			sub.extra = "updated";
		} );
		scope.inTransaction( session -> {
			final var sub = session.createSelectionQuery( "from SimpleSub where id = 3", SimpleSub.class )
					.getSingleResult();
			assertThat( sub.id ).isEqualTo( 3 );
			assertThat( sub.extra ).isEqualTo( "updated" );
			session.remove( sub );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21507")
	void bulkUpdateWithReadOnlyTransformer(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"update Sub set name = 'revised', extra = 'updated' where id.code = 'A'"
			).executeUpdate() ).isEqualTo( 1 );
			final var sub = session.find( Sub.class, new PK( "A", 1 ) );
			assertThat( sub.name ).isEqualTo( "revised" );
			assertThat( sub.extra ).isEqualTo( "updated" );
		} );
	}

	@Test
	public void testIdClass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final IdClassSub sub = session.createSelectionQuery( "from IdClassSub", IdClassSub.class )
					.getSingleResult();
			assertThat( sub.code ).isEqualTo( "B" );
			assertThat( session.find( IdClassSub.class, new IdClassBase.Key( "B", 2 ) ) ).isNotNull();
		} );
	}

	@Entity(name = "SimpleBase")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class SimpleBase {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "code - 10", write = "? + 10")
		int id;
	}

	@Entity(name = "SimpleSub")
	@PrimaryKeyJoinColumn(name = "sub_code")
	static class SimpleSub extends SimpleBase {
		String extra;
	}

	@Embeddable
	public static class PK {
		@Column(name = "code")
		@ColumnTransformer(read = "upper(code)")
		String code;

		@Column(name = "num")
		int num;

		PK() {
		}

		PK(String code, int num) {
			this.code = code;
			this.num = num;
		}
	}

	@Entity(name = "Base")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Base {
		@EmbeddedId
		PK id;

		String name;

		Base() {
		}

		Base(PK id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Sub")
	@PrimaryKeyJoinColumns({
			@PrimaryKeyJoinColumn(name = "sub_code", referencedColumnName = "code"),
			@PrimaryKeyJoinColumn(name = "sub_num", referencedColumnName = "num")
	})
	public static class Sub extends Base {
		String extra;

		Sub() {
		}

		Sub(PK id, String name, String extra) {
			super( id, name );
			this.extra = extra;
		}
	}

	@Entity(name = "IdClassBase")
	@Inheritance(strategy = InheritanceType.JOINED)
	@IdClass(IdClassBase.Key.class)
	public static class IdClassBase {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "upper(code)")
		String code;

		@Id
		@Column(name = "num")
		int num;

		IdClassBase() {
		}

		IdClassBase(String code, int num) {
			this.code = code;
			this.num = num;
		}

		public record Key(String code, int num) {
		}
	}

	@Entity(name = "IdClassSub")
	@PrimaryKeyJoinColumns({
			@PrimaryKeyJoinColumn(name = "sub_code", referencedColumnName = "code"),
			@PrimaryKeyJoinColumn(name = "sub_num", referencedColumnName = "num")
	})
	public static class IdClassSub extends IdClassBase {
		String extra;

		IdClassSub() {
		}

		IdClassSub(String code, int num, String extra) {
			super( code, num );
			this.extra = extra;
		}
	}
}
