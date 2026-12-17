package org.hibernate.orm.test.columntransformer;

import java.util.List;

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
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read expression of a {@link ColumnTransformer} on a column of an
 * {@link IdClass} identifier must be qualified with the table alias, or
 * else a self-join is ambiguous.
 */
@DomainModel(annotatedClasses = IdClassColumnTransformerSelfJoinTest.Item.class)
@SessionFactory
@JiraKey("HHH-20354")
public class IdClassColumnTransformerSelfJoinTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( "a", 1, 1 ) );
			session.persist( new Item( "b", 2, 1 ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	public void testSelfJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<String> codes = session.createSelectionQuery(
					"select b.code from Item a join Item b on a.groupNumber = b.groupNumber"
							+ " where a.code = 'A' and b.code <> 'A'",
					String.class
			).getResultList();
			assertThat( codes ).containsExactly( "B" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void upsertTransformedKey(SessionFactoryScope scope) {
		final var item = new Item( "C", 3, 1 );
		scope.inStatelessTransaction( session -> session.upsert( item ) );
		scope.inSession( session -> {
			final var stored = session.createNativeQuery(
					"select num from Item where code = 'C'",
					Integer.class
			).getSingleResult();
			assertThat( stored ).isEqualTo( 13 );
		} );

		item.groupNumber = 2;
		scope.inStatelessTransaction( session -> session.upsert( item ) );
		scope.inSession( session -> {
			final var updated = session.find( Item.class, new Item.Key( "C", 3 ) );
			assertThat( updated.groupNumber ).isEqualTo( 2 );
		} );
	}

	@Entity(name = "Item")
	@IdClass(Item.Key.class)
	public static class Item {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "upper(code)")
		String code;

		@Id
		@Column(name = "num")
		@ColumnTransformer(read = "num - 10", write = "? + 10")
		int number;

		int groupNumber;

		Item() {
		}

		Item(String code, int number, int groupNumber) {
			this.code = code;
			this.number = number;
			this.groupNumber = groupNumber;
		}

		public record Key(String code, int number) {
		}
	}
}
