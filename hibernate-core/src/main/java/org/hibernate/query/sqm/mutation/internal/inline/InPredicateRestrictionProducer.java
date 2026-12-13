package org.hibernate.query.sqm.mutation.internal.inline;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.exec.spi.ExecutionContext;

/**
 * MatchingIdRestrictionProducer producing a restriction based on an in-values-list predicate.  E.g.:
 *
 * ````
 * delete
 * from
 *     entity-table
 * where
 *     ( id ) in (
 *         ( 1 ),
 *         ( 2 ),
 *         ( 3 ),
 *         ( 4 )
 *     )
 * ````
 *
 * @author Steve Ebersole
 */
public class InPredicateRestrictionProducer implements MatchingIdRestrictionProducer {

	@Override
	public List<Expression> produceIdExpressionList(List<Object> ids, EntityMappingType entityDescriptor) {
		final List<Expression> inListExpressions = new ArrayList<>( ids.size() );
		final EntityIdentifierMapping identifierMapping = entityDescriptor.getIdentifierMapping();
		if ( identifierMapping instanceof BasicValuedModelPart basicValuedModelPart ) {
			for ( var id : ids ) {
				inListExpressions.add( new QueryLiteral<>( id, basicValuedModelPart ) );
			}
		}
		else {
			final int jdbcTypeCount = identifierMapping.getJdbcTypeCount();
			for ( int i = 0; i < ids.size(); i++ ) {
				final Object[] id = (Object[]) ids.get( i );
				final List<Expression> tupleElements = new ArrayList<>( jdbcTypeCount );
				inListExpressions.add( new SqlTuple( tupleElements, identifierMapping ) );
				identifierMapping.forEachJdbcType( (index, jdbcMapping) -> {
					tupleElements.add( new QueryLiteral<>( id[index], (BasicValuedMapping) jdbcMapping ) );
				} );
			}
		}
		return inListExpressions;
	}

	@Override
	public InListPredicate produceRestriction(
			Expression key,
			List<Expression> idExpressions,
			ExecutionContext executionContext) {
		assert !idExpressions.isEmpty();
		return new InListPredicate( key, idExpressions );
	}
}
