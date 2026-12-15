package org.hibernate.orm.test.query.hql.set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.query.internal.SelectionQueryImpl;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.JdbcSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.JdbcSettings.DIALECT;

/// Sybase ASE renders the pagination of a query group as a `top` clause of a
/// wrapper. The statements are only generated, and never executed.
@DomainModel(annotatedClasses = SybaseASESetOperationPaginationRenderingTest.Item.class)
@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = {
		@Setting(name = DIALECT, value = "org.hibernate.dialect.SybaseASEDialect"),
		@Setting(name = ALLOW_METADATA_ON_BOOT, value = "false")
})
@SessionFactory(exportSchema = false)
public class SybaseASESetOperationPaginationRenderingTest {

	@Test
	void limitedUnion(SessionFactoryScope scope) {
		final String sql = translate(
				scope,
				"(select a.id from Item a union all select b.id from Item b) order by 1 limit 5"
		);
		assertThat( sql ).isEqualTo(
				"select top 5 grp_0_.* from (select i1_0.id c0 from Item i1_0"
						+ " union all select i2_0.id c0 from Item i2_0) grp_0_ order by 1"
		);
	}

	@Test
	void limitedUnionNestedInOrderedQueryGroup(SessionFactoryScope scope) {
		final String sql = translate(
				scope,
				"((select a.id from Item a union all select b.id from Item b) order by 1 limit 5) order by 1 desc"
		);
		// the limit and the ordering of the inner query group apply to the same wrapper
		assertThat( sql ).isEqualTo(
				"select grp_0_.* from (select top 5 grp_1_.* from (select i1_0.id c0 from Item i1_0"
						+ " union all select i2_0.id c0 from Item i2_0) grp_1_ order by 1) grp_0_ order by 1 desc"
		);
	}

	private static String translate(SessionFactoryScope scope, String hql) {
		return scope.fromSession( session -> {
			final var query = (SelectionQueryImpl<?>) session.createSelectionQuery( hql, Integer.class );
			final var factory = session.getFactory();
			final var interpretation = factory.getQueryEngine().getSqmTranslatorFactory()
					.createSelectTranslator(
							new SqmTranslationRequest.Select(
									query.getSqmStatement(),
									query.getQueryOptions(),
									query.getDomainParameterXref(),
									query.getParameterBindings(),
									session.getLoadQueryInfluencers(),
									factory.getSqlTranslationEngine(),
									true
							)
					)
					.translate();
			return factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
					.buildTranslator( new SqlAstTranslationRequest.Select( factory, interpretation.getSqlAst() ) )
					.translate( JdbcParameterBindings.NO_BINDINGS, query.getQueryOptions() )
					.getSqlString();
		} );
	}

	@Entity(name = "Item")
	public static class Item {
		@Id
		Integer id;
	}
}
