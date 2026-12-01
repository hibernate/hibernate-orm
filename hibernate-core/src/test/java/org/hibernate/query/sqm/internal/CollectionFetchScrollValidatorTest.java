package org.hibernate.query.sqm.internal;

import org.hibernate.query.SortDirection;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.junit.jupiter.api.Test;

import jakarta.persistence.criteria.Nulls;

import static org.assertj.core.api.Assertions.assertThat;

class CollectionFetchScrollValidatorTest {
	@Test
	void rewrittenSortPreservesMappingOrigin() {
		var type = new TypeConfiguration().getBasicTypeRegistry().resolve( StandardBasicTypes.STRING );
		var expression = new ColumnReference( "original", "name", false, null, type );
		var replacement = new ColumnReference( "rewritten", "name", false, null, type );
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
