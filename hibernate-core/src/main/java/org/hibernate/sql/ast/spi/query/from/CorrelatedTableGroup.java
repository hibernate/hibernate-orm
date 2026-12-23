package org.hibernate.sql.ast.spi.query.from;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBase;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;

/**
 * A virtual {@link TableReference} for correlated roots.
 * Table group joins are pushed into the from clause as roots and join predicates to the where clause.
 *
 * @author Christian Beikov
 */
public class CorrelatedTableGroup extends AbstractTableGroup {
	private final TableGroup correlatedTableGroup;
	private final QuerySpec querySpec;
	private final Consumer<Predicate> joinPredicateConsumer;
	private final @Nullable Function<String, TableGroupJoin> localJoinCreator;
	private final Map<String, TableReference> localTableReferences;
	private final @Nullable TableGroup joinParent;

	public CorrelatedTableGroup(
			TableGroup correlatedTableGroup,
			SqlAliasBase sqlAliasBase,
			QuerySpec querySpec,
			Consumer<Predicate> joinPredicateConsumer,
			SessionFactoryImplementor sessionFactory) {
		this( correlatedTableGroup, sqlAliasBase, querySpec, joinPredicateConsumer, sessionFactory, null );
	}

	public CorrelatedTableGroup(
			TableGroup correlatedTableGroup,
			SqlAliasBase sqlAliasBase,
			QuerySpec querySpec,
			Consumer<Predicate> joinPredicateConsumer,
			SessionFactoryImplementor sessionFactory,
			@Nullable Function<String, TableGroupJoin> localJoinCreator
	) {
		this(
				correlatedTableGroup,
				sqlAliasBase,
				querySpec,
				joinPredicateConsumer,
				sessionFactory,
				localJoinCreator,
				null
		);
	}

	private CorrelatedTableGroup(
			TableGroup correlatedTableGroup,
			SqlAliasBase sqlAliasBase,
			QuerySpec querySpec,
			Consumer<Predicate> joinPredicateConsumer,
			SessionFactoryImplementor sessionFactory,
			@Nullable Function<String, TableGroupJoin> localJoinCreator,
			@Nullable TableGroup joinParent
	) {
		super(
				true,
				correlatedTableGroup.getNavigablePath(),
				(TableGroupProducer) correlatedTableGroup.getExpressionType(),
				null,
				sqlAliasBase,
				sessionFactory
		);
		this.correlatedTableGroup = correlatedTableGroup;
		this.querySpec = querySpec;
		this.joinPredicateConsumer = joinPredicateConsumer;
		this.localJoinCreator = localJoinCreator;
		this.localTableReferences = localJoinCreator == null ? Collections.emptyMap() : new HashMap<>();
		this.joinParent = joinParent;
	}

	/**
	 * A correlated path joined to another root must resolve its secondary
	 * tables in that root's join chain, before the join that uses them.
	 */
	public CorrelatedTableGroup forJoin(TableGroup parent) {
		return localJoinCreator == null ? this : new CorrelatedTableGroup(
				correlatedTableGroup,
				getSqlAliasBase(),
				querySpec,
				joinPredicateConsumer,
				getSessionFactory(),
				localJoinCreator,
				parent
		);
	}

	public TableGroup getCorrelatedTableGroup() {
		return correlatedTableGroup;
	}

	/**
	 * A join is added to the from clause of the subquery as a root, with its
	 * predicate in the where clause, so it is always an inner join.
	 */
	@Override
	public boolean canUseLeftJoins() {
		return false;
	}

	@Override
	public void addTableGroupJoin(TableGroupJoin join) {
		assert !getTableGroupJoins().contains( join );
		addRoot( join );
		super.addTableGroupJoin( join );
	}

	@Override
	public void prependTableGroupJoin(NavigablePath navigablePath, TableGroupJoin join) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void addNestedTableGroupJoin(TableGroupJoin join) {
		assert !getTableGroupJoins().contains( join );
		addRoot( join );
		super.addNestedTableGroupJoin( join );
	}

	private void addRoot(TableGroupJoin join) {
		assert join.getJoinType() == SqlAstJoinType.INNER;
		querySpec.getFromClause().addRoot( join.getJoinedGroup() );
		if ( join.getPredicate() != null ) {
			joinPredicateConsumer.accept( join.getPredicate() );
		}
		else if ( join.getJoinedGroup() instanceof LazyTableGroup lazyTableGroup ) {
			// Wait for the table group to get initialized before consuming the predicate
			lazyTableGroup.setTableGroupInitializerCallback(
					tableGroup -> joinPredicateConsumer.accept( join.getPredicate() )
			);
		}
	}

	/**
	 * A secondary table joined after the enclosing ON clause is not visible
	 * to this correlation. Join it once in the subquery instead.
	 */
	private @Nullable TableReference getLocalTableReference(String tableExpression, boolean resolve) {
		if ( localJoinCreator == null ) {
			return null;
		}
		return resolve
				? localTableReferences.computeIfAbsent( tableExpression, this::createLocalTableReference )
				: localTableReferences.get( tableExpression );
	}

	private @Nullable TableReference createLocalTableReference(String tableExpression) {
		final var join = localJoinCreator.apply( tableExpression );
		if ( join == null ) {
			return null;
		}
		if ( joinParent == null ) {
			addRoot( join );
		}
		else {
			// Let the association join decide whether a missing row eliminates the parent.
			join.setJoinType( SqlAstJoinType.LEFT );
			joinParent.addTableGroupJoin( join );
		}
		return join.getJoinedGroup().getPrimaryTableReference();
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			ValuedModelPart modelPart,
			String tableExpression,
			boolean resolve) {
		final var local = getLocalTableReference( tableExpression, resolve );
		if ( local != null ) {
			return local;
		}
		final TableReference tableReference = correlatedTableGroup.getTableReference(
				navigablePath,
				modelPart,
				tableExpression,
				resolve
		);
		if ( tableReference != null ) {
			return tableReference;
		}
		for ( TableGroupJoin tableGroupJoin : getNestedTableGroupJoins() ) {
			final TableReference groupTableReference = tableGroupJoin.getJoinedGroup()
					.getPrimaryTableReference()
					.getTableReference( navigablePath, modelPart, tableExpression, resolve );
			if ( groupTableReference != null ) {
				return groupTableReference;
			}
		}
		for ( TableGroupJoin tableGroupJoin : getTableGroupJoins() ) {
			final TableReference groupTableReference = tableGroupJoin.getJoinedGroup()
					.getPrimaryTableReference()
					.getTableReference( navigablePath, modelPart, tableExpression, resolve );
			if ( groupTableReference != null ) {
				return groupTableReference;
			}
		}
		return null;
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			String tableExpression,
			boolean resolve) {
		final var local = getLocalTableReference( tableExpression, resolve );
		if ( local != null ) {
			return local;
		}
		final TableReference tableReference = correlatedTableGroup.getTableReference(
				navigablePath,
				tableExpression,
				resolve
		);
		if ( tableReference != null ) {
			return tableReference;
		}
		for ( TableGroupJoin tableGroupJoin : getNestedTableGroupJoins() ) {
			final TableReference groupTableReference = tableGroupJoin.getJoinedGroup()
					.getPrimaryTableReference()
					.getTableReference( navigablePath, tableExpression, resolve );
			if ( groupTableReference != null ) {
				return groupTableReference;
			}
		}
		for ( TableGroupJoin tableGroupJoin : getTableGroupJoins() ) {
			final TableReference groupTableReference = tableGroupJoin.getJoinedGroup()
					.getPrimaryTableReference()
					.getTableReference( navigablePath, tableExpression, resolve );
			if ( groupTableReference != null ) {
				return groupTableReference;
			}
		}
		return null;
	}

	@Override
	public void applyAffectedTableNames(Consumer<String> nameCollector) {
		getPrimaryTableReference().applyAffectedTableNames( nameCollector );
	}

	@Override
	public TableReference getPrimaryTableReference() {
		return correlatedTableGroup.getPrimaryTableReference();
	}

	@Override
	public List<TableReferenceJoin> getTableReferenceJoins() {
		return Collections.emptyList();
	}

	public Consumer<Predicate> getJoinPredicateConsumer() {
		return joinPredicateConsumer;
	}

	@Override
	public TableGroup findCompatibleJoinedGroup(TableGroupJoinProducer joinProducer, SqlAstJoinType requestedJoinType) {
		final TableGroup compatibleJoinedGroup = super.findCompatibleJoinedGroup( joinProducer, requestedJoinType );
		return compatibleJoinedGroup == null ? correlatedTableGroup.findCompatibleJoinedGroup(
				joinProducer,
				requestedJoinType
		) : compatibleJoinedGroup;
	}
}
