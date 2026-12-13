package org.hibernate.query.sqm.mutation.internal.inline;

import java.util.List;

import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.exec.spi.ExecutionContext;

/**
 * Strategy (pattern) for producing the restriction used when mutating a
 * particular table in the group of tables
 *
 * @author Steve Ebersole
 */
public interface MatchingIdRestrictionProducer {
	/**
	 * Create the expressions representing the matching identifiers.
	 */
	List<Expression> produceIdExpressionList(List<Object> ids, EntityMappingType entityDescriptor);

	/**
	 * Restrict the given key to the matching identifiers.
	 */
	Predicate produceRestriction(Expression key, List<Expression> idExpressions, ExecutionContext executionContext);
}
