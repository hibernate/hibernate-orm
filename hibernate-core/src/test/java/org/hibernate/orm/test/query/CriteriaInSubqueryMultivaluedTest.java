package org.hibernate.orm.test.query;

import java.util.List;

import org.hibernate.dialect.HSQLDialect;
import org.hibernate.testing.orm.domain.gambit.BasicEntity;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = BasicEntity.class)
@SessionFactory(useCollectingStatementInspector = true)
@JiraKey("HHH-18044")
class CriteriaInSubqueryMultivaluedTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new BasicEntity( 1, "first" ) );
			session.persist( new BasicEntity( 2, "second" ) );
			session.persist( new BasicEntity( 3, "third" ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void criteriaInSubquery(SessionFactoryScope scope) {
		assertCriteriaSubquery( scope, false, List.of( 1, 2 ) );
	}

	@Test
	void criteriaNotInSubquery(SessionFactoryScope scope) {
		assertCriteriaSubquery( scope, true, List.of( 3 ) );
	}

	private void assertCriteriaSubquery(SessionFactoryScope scope, boolean negated, List<Integer> expected) {
		scope.inTransaction( session -> {
			final var cb = session.getCriteriaBuilder();
			final var cq = cb.createQuery( Integer.class );
			final var root = cq.from( BasicEntity.class );
			final var sub = cq.subquery( Integer.class );
			final var subRoot = sub.from( BasicEntity.class );
			sub.select( subRoot.get( "id" ) ).where( cb.lessThan( subRoot.<Integer>get( "id" ), 3 ) );
			final var in = cb.in( root.<Integer>get( "id" ) ).value( sub );
			cq.select( root.get( "id" ) ).where( negated ? cb.not( in ) : in ).orderBy( cb.asc( root.get( "id" ) ) );
			scope.getCollectingStatementInspector().clear();
			assertThat( session.createQuery( cq ).getResultList() ).containsExactlyElementsOf( expected );
			assertThat( scope.getCollectingStatementInspector().getSqlQueries() ).hasSize( 1 );
			assertThat( scope.getCollectingStatementInspector().getSqlQueries().get( 0 ) )
					.containsPattern( "(?i)\\bin\\s*\\(\\s*select\\b" );
		} );
	}

	@Test
	void hqlSubqueryControl(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createQuery(
				"select e.id from BasicEntity e where e.id in (select s.id from BasicEntity s where s.id < 3) order by e.id",
				Integer.class
		).getResultList() ).containsExactly( 1, 2 ) );
	}

	@Test
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = "HSQLDB rejects a scalar subquery mixed with other IN-list values")
	void mixedScalarSubqueryAndLiteralControl(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var cb = session.getCriteriaBuilder();
			final var cq = cb.createQuery( Integer.class );
			final var root = cq.from( BasicEntity.class );
			final var sub = cq.subquery( Integer.class );
			final var subRoot = sub.from( BasicEntity.class );
			sub.select( subRoot.get( "id" ) ).where( cb.equal( subRoot.get( "id" ), 1 ) );
			cq.select( root.get( "id" ) ).where( cb.in( root.<Integer>get( "id" ) ).value( sub ).value( 3 ) )
					.orderBy( cb.asc( root.get( "id" ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).containsExactly( 1, 3 );
		} );
	}
}
