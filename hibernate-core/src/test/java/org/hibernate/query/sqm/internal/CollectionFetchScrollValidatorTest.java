package org.hibernate.query.sqm.internal;

import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.junit.jupiter.api.Test;

import jakarta.persistence.criteria.Nulls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class CollectionFetchScrollValidatorTest {
	@Test
	void ordinaryQueriesDoNotRenderHql() {
		var sqm = mock( SqmSelectStatement.class );
		CollectionFetchScrollValidator.prepare( new SelectStatement( new QuerySpec( true ) ), sqm );
		verifyNoInteractions( sqm );
	}

	@Test
	void rewrittenSortPreservesMappingOrigin() {
		var expression = mock( Expression.class );
		var replacement = mock( Expression.class );
		var requested = new SortSpecification( expression, SortDirection.DESCENDING, Nulls.LAST, true );
		var mapped = requested.asCollectionOrder();
		var rewritten = mapped.withSortExpression( replacement );
		assertThat( requested.isCollectionOrder() ).isFalse();
		assertThat( requested.withSortExpression( replacement ).isCollectionOrder() ).isFalse();
		assertThat( rewritten.isCollectionOrder() ).isTrue();
		assertThat( rewritten.getSortExpression() ).isSameAs( replacement );
		assertThat( rewritten.getSortOrder() ).isEqualTo( SortDirection.DESCENDING );
		assertThat( rewritten.getNullPrecedence() ).isEqualTo( Nulls.LAST );
		assertThat( rewritten.isIgnoreCase() ).isTrue();
	}
}
