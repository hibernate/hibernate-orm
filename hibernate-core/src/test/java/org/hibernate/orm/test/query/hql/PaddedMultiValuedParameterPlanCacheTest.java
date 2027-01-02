package org.hibernate.orm.test.query.hql;

import java.util.List;

import org.hibernate.dialect.H2Dialect;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.QuerySettings.IN_CLAUSE_PARAMETER_PADDING;

@ServiceRegistry(settings = @Setting(name = IN_CLAUSE_PARAMETER_PADDING, value = "true"))
@Jira("https://hibernate.atlassian.net/browse/HHH-21549")
class PaddedMultiValuedParameterPlanCacheTest extends MultiValuedParameterPlanCacheTest {

	@Test
	void listsPaddedToSameSizeSharePlan(SessionFactoryScope scope) {
		var hql = "select b.id from Book b where b.title in (:titles) order by b.id";
		assertIds( scope, hql, "titles", List.of( "a", "b", "z" ), MISS, 1L, 2L );
		assertIds( scope, hql, "titles", List.of( "z", "y", "x", "c" ), HIT, 3L );
		assertIds( scope, hql, "titles", List.of( "b", "c", "a" ), HIT, 1L, 2L, 3L );
		assertIds( scope, hql, "titles", List.of( "a", "b", "x", "y", "z" ), MISS, 1L, 2L );
	}

	@Test
	@RequiresDialect(H2Dialect.class)
	void functionsTakeOnlyBoundValues(SessionFactoryScope scope) {
		var hql = """
				select b.id from Book b
				where b.title in (:names) and concat('', :names) = 'ROW (a, b, c)'
				order by b.id
				""";
		assertIds( scope, hql, "names", List.of( "a", "b", "c" ), MISS, 1L, 2L, 3L );
		assertIds( scope, hql, "names", List.of( "a", "b", "c", "c" ), HIT );
		assertIds( scope, hql, "names", List.of( "a", "b", "c" ), HIT, 1L, 2L, 3L );
	}
}
