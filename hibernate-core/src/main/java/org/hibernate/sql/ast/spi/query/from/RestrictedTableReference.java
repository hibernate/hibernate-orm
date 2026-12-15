package org.hibernate.sql.ast.spi.query.from;

import java.util.List;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateContainer;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

/**
 * A lateral subquery which reads the rows of a table matching a restriction. It takes
 * the place of the table under the same identification variable, and so the restriction
 * may refer to the tables preceding it in the {@code from} clause.
 */
public class RestrictedTableReference extends QueryPartTableReference implements PredicateContainer {
	private final TableReference tableReference;

	/**
	 * @param tableReference the table to read
	 */
	public RestrictedTableReference(
			TableReference tableReference,
			TableGroupProducer tableGroupProducer,
			NavigablePath navigablePath,
			SessionFactoryImplementor sessionFactory) {
		super(
				new SelectStatement( createQuerySpec( new StandardTableGroup(
						true,
						navigablePath,
						tableGroupProducer,
						tableReference.getIdentificationVariable(),
						tableReference,
						null,
						sessionFactory
				) ) ),
				tableReference.getIdentificationVariable(),
				List.of(),
				true,
				sessionFactory
		);
		this.tableReference = tableReference;
	}

	private static QuerySpec createQuerySpec(TableGroup tableGroup) {
		final var querySpec = new QuerySpec( false, 1 );
		querySpec.getFromClause().addRoot( tableGroup );
		querySpec.getSelectClause().addSqlSelection( new SqlSelectionImpl( Star.INSTANCE ) );
		return querySpec;
	}

	/**
	 * Determines where a restriction on the given table of a joined table group belongs:
	 * in the subquery which reads the table, if there is one, or else in the given join.
	 */
	public static PredicateContainer restrictionsOn(
			TableReference tableReference, TableGroup tableGroup, PredicateContainer join) {
		return tableGroup.getPrimaryTableReference() instanceof RestrictedTableReference restrictedTableReference
				&& restrictedTableReference.getIdentificationVariable().equals( tableReference.getIdentificationVariable() )
						? restrictedTableReference
						: join;
	}

	/**
	 * The primary table of the given table group, even if a lateral subquery reads it.
	 */
	public static NamedTableReference primaryTableOf(TableGroup tableGroup) {
		final var primaryTableReference = tableGroup.getPrimaryTableReference();
		return (NamedTableReference)
				( primaryTableReference instanceof RestrictedTableReference restrictedTableReference
						? restrictedTableReference.tableReference
						: primaryTableReference );
	}

	/**
	 * Restricts the rows read by the subquery.
	 */
	@Override
	public void applyPredicate(Predicate predicate) {
		getStatement().getQuerySpec().applyPredicate( predicate );
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			String tableExpression,
			boolean resolve) {
		return tableReference.getTableReference( navigablePath, tableExpression, resolve );
	}

	@Override
	public TableReference resolveTableReference(
			NavigablePath navigablePath,
			String tableExpression) {
		return tableReference.resolveTableReference( navigablePath, tableExpression );
	}

	@Override
	public TableReference resolveTableReference(
			NavigablePath navigablePath,
			ValuedModelPart modelPart,
			String tableExpression) {
		return tableReference.resolveTableReference( navigablePath, modelPart, tableExpression );
	}
}
