package org.hibernate.query.sqm.mutation.internal.inline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.TableReference;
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
	public List<Expression> produceIdExpressionList(List<Object> idsAndFks, EntityMappingType entityDescriptor) {
		final List<Expression> inListExpressions = new ArrayList<>( idsAndFks.size() );
		final EntityIdentifierMapping identifierMapping = entityDescriptor.getIdentifierMapping();
		if ( identifierMapping instanceof BasicValuedModelPart basicValuedModelPart ) {
			for ( int i = 0; i < idsAndFks.size(); i++ ) {
				// a row which also holds foreign key values is an array
				final Object row = idsAndFks.get( i );
				final Object id = row.getClass() == Object[].class ? ( (Object[]) row )[0] : row;
				inListExpressions.add( new QueryLiteral<>( id, basicValuedModelPart ) );
			}
		}
		else {
			final int jdbcTypeCount = identifierMapping.getJdbcTypeCount();
			for ( int i = 0; i < idsAndFks.size(); i++ ) {
				final Object[] id = (Object[]) idsAndFks.get( i );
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
	public List<Expression> produceFkExpressionList(List<Object> idsAndFks, int valueIndex, ModelPart valueModelPart) {
		final List<Expression> inListExpressions = new ArrayList<>( idsAndFks.size() );
		final int jdbcTypeCount = valueModelPart.getJdbcTypeCount();
		for ( int i = 0; i < idsAndFks.size(); i++ ) {
			final Object[] row = (Object[]) idsAndFks.get( i );
			if ( jdbcTypeCount == 1 ) {
				inListExpressions.add(
						new QueryLiteral<>( row[valueIndex], (BasicValuedMapping) valueModelPart.getSingleJdbcMapping() )
				);
			}
			else {
				final List<Expression> tupleElements = new ArrayList<>( jdbcTypeCount );
				inListExpressions.add( new SqlTuple( tupleElements, valueModelPart ) );
				valueModelPart.forEachJdbcType( (index, jdbcMapping) -> {
					tupleElements.add( new QueryLiteral<>( row[valueIndex + index], (BasicValuedMapping) jdbcMapping ) );
				} );
			}
		}
		return inListExpressions;
	}

	@Override
	public InListPredicate produceRestriction(
			List<Expression> matchingIdValueExpressions,
			EntityMappingType entityDescriptor,
			int valueIndex,
			ModelPart valueModelPart,
			TableReference mutatingTableReference,
			Supplier<Consumer<SelectableConsumer>> columnsToMatchVisitationSupplier,
			ExecutionContext executionContext) {
		assert matchingIdValueExpressions != null;
		assert ! matchingIdValueExpressions.isEmpty();

		final EntityIdentifierMapping identifierMapping = entityDescriptor.getIdentifierMapping();
		final int idColumnCount = identifierMapping.getJdbcTypeCount();
		assert idColumnCount > 0;

		final List<ColumnReference> columnReferences = new ArrayList<>( idColumnCount );
		final SelectableConsumer selectableConsumer = (columnIndex, selection) -> {
			columnReferences.add(
					new ColumnReference(
							mutatingTableReference,
							selection
					)
			);
		};
		if ( columnsToMatchVisitationSupplier == null ) {
			identifierMapping.forEachSelectable( selectableConsumer );
		}
		else {
			columnsToMatchVisitationSupplier.get().accept( selectableConsumer );
		}

		final Expression inFixture = columnReferences.size() == 1
				? columnReferences.get( 0 )
				: new SqlTuple( columnReferences, valueModelPart == null ? identifierMapping : valueModelPart );
		return new InListPredicate( inFixture, matchingIdValueExpressions );
	}
}
