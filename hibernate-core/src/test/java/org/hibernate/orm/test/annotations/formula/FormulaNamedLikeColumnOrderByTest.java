package org.hibernate.orm.test.annotations.formula;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Formula;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ordering by a {@link Formula} attribute whose name is also the column name of another attribute.
 */
@DomainModel(annotatedClasses = FormulaNamedLikeColumnOrderByTest.Item.class)
@SessionFactory
@JiraKey("HHH-21246")
public class FormulaNamedLikeColumnOrderByTest {

	// ordered by the formula: DONE (2), NEW (1), REMOVED (3)
	private static final List<Long> FORMULA_ORDER = List.of( 2L, 1L, 3L );

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1L, "NEW", null ) );
			session.persist( new Item( 2L, "DONE", null ) );
			session.persist( new Item( 3L, "DONE", Instant.parse( "2026-01-01T00:00:00Z" ) ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testOrderByFormulaSelectingTheEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Item> items = session.createSelectionQuery( "from Item i order by i.state, i.id", Item.class )
					.getResultList();
			assertThat( items ).extracting( item -> item.id ).containsExactlyElementsOf( FORMULA_ORDER );
		} );
	}

	@Test
	public void testOrderByFormulaSelectingTheEntityWithCriteria(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Item.class );
			final var root = query.from( Item.class );
			query.select( root ).orderBy( builder.asc( root.get( "state" ) ), builder.asc( root.get( "id" ) ) );
			assertThat( session.createQuery( query ).getResultList() )
					.extracting( item -> item.id ).containsExactlyElementsOf( FORMULA_ORDER );
		} );
	}

	@Test
	public void testOrderByFormulaSelectingTheId(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select i.id from Item i order by i.state, i.id", Long.class )
						.getResultList()
		).containsExactlyElementsOf( FORMULA_ORDER ) );
	}

	@Test
	public void testOrderByFormulaNotNamedLikeAColumn(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "from Item i order by i.shownState, i.id", Item.class )
						.getResultList()
		).extracting( item -> item.id ).containsExactlyElementsOf( FORMULA_ORDER ) );
	}

	@Test
	public void testOrderByTheColumnAttribute(SessionFactoryScope scope) {
		// the attribute mapped to the "state" column still orders by that column: DONE (2, 3), NEW (1)
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "from Item i order by i.savedState, i.id", Item.class )
						.getResultList()
		).extracting( item -> item.id ).containsExactly( 2L, 3L, 1L ) );
	}

	@Test
	public void testFormulaValueOfTheLoadedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Item item = session.createSelectionQuery( "from Item i where i.id = 3", Item.class )
					.getSingleResult();
			assertThat( item.state ).isEqualTo( "REMOVED" );
			assertThat( item.shownState ).isEqualTo( "REMOVED" );
			assertThat( item.savedState ).isEqualTo( "DONE" );
		} );
		scope.inTransaction( session -> {
			final Item item = session.find( Item.class, 3L );
			assertThat( item.state ).isEqualTo( "REMOVED" );
			assertThat( item.savedState ).isEqualTo( "DONE" );
		} );
	}

	@Entity(name = "Item")
	@Table(name = "item")
	public static class Item {
		@Id
		Long id;

		@Column(name = "state")
		String savedState;

		@Column(name = "deleted_at")
		Instant deletedAt;

		@Formula("case when deleted_at is not null then 'REMOVED' else state end")
		String state;

		@Formula("case when deleted_at is not null then 'REMOVED' else state end")
		String shownState;

		Item() {
		}

		Item(Long id, String savedState, Instant deletedAt) {
			this.id = id;
			this.savedState = savedState;
			this.deletedAt = deletedAt;
		}
	}
}
