package org.hibernate.query.sqm.mutation.internal.inline;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.TableReference;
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
	 * Produces a list of expression for which a restriction can be produced per-table.
	 */
	List<Expression> produceIdExpressionList(List<Object> idsAndFks, EntityMappingType entityDescriptor);

	/**
	 * Produces a list of expressions for the foreign key values in each row,
	 * for which a restriction on a collection table can be produced.
	 *
	 * @param valueIndex The index of the first foreign key value in each row
	 * @param valueModelPart The target of the foreign key
	 */
	List<Expression> produceFkExpressionList(List<Object> idsAndFks, int valueIndex, ModelPart valueModelPart);

	/**
	 * Produce the restriction predicate
	 *
	 * @param idExpressions The matching id value expressions.
	 * @param mutatingTableReference The TableReference for the table being mutated
	 * @param columnsToMatchVisitationSupplier The columns against which to restrict the mutations
	 */
	Predicate produceRestriction(
			List<Expression> idExpressions,
			EntityMappingType entityDescriptor,
			int valueIndex,
			ModelPart valueModelPart,
			TableReference mutatingTableReference,
			Supplier<Consumer<SelectableConsumer>> columnsToMatchVisitationSupplier,
			ExecutionContext executionContext);
}
