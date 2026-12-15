package org.hibernate.temporal.audit;

import java.util.List;
import java.util.regex.Pattern;

import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.sql.ast.spi.SubquerySupport;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.JdbcSettings.DIALECT;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;

/**
 * Runs {@link AuditJoinTest} with a dialect which supports a lateral subquery,
 * but no subquery in a join condition.
 */
@RequiresDialect(HSQLDialect.class)
@SessionFactory(useCollectingStatementInspector = true)
@ServiceRegistry(settings = {
		@Setting(name = DIALECT, value = "org.hibernate.temporal.audit.AuditLateralJoinTest$LateralDialect"),
		@Setting(name = CHANGESET_ID_SUPPLIER, value = "org.hibernate.temporal.audit.AuditJoinTest$TxIdSupplier")
})
class AuditLateralJoinTest extends AuditJoinTest {
	private static final Pattern SUBQUERY_IN_JOIN_CONDITION =
			Pattern.compile( " on (?:(?! join | where ).)*\\(select " );

	public static class LateralDialect extends HSQLDialect {
		@Override
		public SubquerySupport getSubquerySupport() {
			return SubquerySupport.builder( super.getSubquerySupport() )
					.feature( SubquerySupport.Feature.JOIN_CONDITION, false )
					.build();
		}
	}

	@AfterEach
	void noSubqueryInJoinCondition(SessionFactoryScope scope) {
		final var statementInspector = scope.getCollectingStatementInspector();
		final var sqlQueries = List.copyOf( statementInspector.getSqlQueries() );
		statementInspector.clear();
		assertThat( sqlQueries ).noneMatch( SUBQUERY_IN_JOIN_CONDITION.asPredicate() );
	}

	@Test
	@Override
	void rightJoin(SessionFactoryScope scope) {
		super.rightJoin( scope );
		// the condition of a right join keeps the subquery
		scope.getCollectingStatementInspector().clear();
	}

	@Test
	@Override
	@Disabled("HSQLDB does not resolve a reference out of a parenthesized join")
	void conditionOnSuperclassColumn(SessionFactoryScope scope) {
	}
}
