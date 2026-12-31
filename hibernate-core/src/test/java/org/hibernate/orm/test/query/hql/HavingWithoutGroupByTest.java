package org.hibernate.orm.test.query.hql;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-21387")
@DomainModel(annotatedClasses = HavingWithoutGroupByTest.Book.class)
@SessionFactory
class HavingWithoutGroupByTest {
	@BeforeAll
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Book( 1, 10 ) );
			session.persist( new Book( 2, 20 ) );
			session.persist( new Book( 3, 20 ) );
		} );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void havingWithoutGroupByHql(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select count(*) from Book b where b.price > :price having count(*) > :minimum",
					Long.class
			);
			assertThat( query.setParameter( "price", 10 ).setParameter( "minimum", 1L ).getResultList() )
					.containsExactly( 2L );
			assertThat( query.setParameter( "minimum", 2L ).getResultList() ).isEmpty();
			assertThat( query.setParameter( "price", 30 ).setParameter( "minimum", -1L ).getResultList() )
					.containsExactly( 0L );
			assertThat( query.setParameter( "minimum", 0L ).getResultList() ).isEmpty();
		} );
	}

	@Test
	void havingWithoutGroupByCriteria(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var cb = session.getCriteriaBuilder();
			final var criteria = cb.createQuery( Long.class );
			final var book = criteria.from( Book.class );
			final var price = cb.parameter( Integer.class, "price" );
			final var minimum = cb.parameter( Long.class, "minimum" );
			final var count = cb.count( book );
			criteria.select( count );
			criteria.where( cb.gt( book.<Integer>get( "price" ), price ) );
			criteria.having( cb.gt( count, minimum ) );
			final var query = session.createSelectionQuery( criteria );
			assertThat( query.setParameter( "price", 10 ).setParameter( "minimum", 1L ).getResultList() )
					.containsExactly( 2L );
			assertThat( query.setParameter( "minimum", 2L ).getResultList() ).isEmpty();
			assertThat( query.setParameter( "price", 30 ).setParameter( "minimum", -1L ).getResultList() )
					.containsExactly( 0L );
			assertThat( query.setParameter( "minimum", 0L ).getResultList() ).isEmpty();
		} );
	}

	@Test
	void havingWithGroupBy(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
				"select count(*) from Book b group by b.price having count(*) > 1", Long.class
		).getResultList() ).containsExactly( 2L ) );
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		Integer id;
		Integer price;

		Book() {
		}

		Book(Integer id, Integer price) {
			this.id = id;
			this.price = price;
		}
	}
}
