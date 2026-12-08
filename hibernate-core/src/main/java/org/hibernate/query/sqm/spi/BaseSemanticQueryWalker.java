package org.hibernate.query.sqm.spi;

import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.AssertionFailure;
import org.hibernate.metamodel.model.domain.internal.AnyDiscriminatorSqmPath;
import org.hibernate.query.sqm.InterpretationException;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteContainer;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.domain.NonAggregatedCompositeSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmAnyValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmBasicValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmCorrelation;
import org.hibernate.query.sqm.tree.spi.domain.SqmCteRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmDerivedRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmElementAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmEmbeddedValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmFkExpression;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexedCollectionAccessPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmMapEntryReference;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralPartJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedPath;
import org.hibernate.query.sqm.tree.spi.expression.AsWrapperSqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.JpaCriteriaParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmAggregateFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmAny;
import org.hibernate.query.sqm.tree.spi.expression.SqmAnyDiscriminatorValue;
import org.hibernate.query.sqm.tree.spi.expression.SqmBinaryArithmetic;
import org.hibernate.query.sqm.tree.spi.expression.SqmByUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSearched;
import org.hibernate.query.sqm.tree.spi.expression.SqmCaseSimple;
import org.hibernate.query.sqm.tree.spi.expression.SqmCastTarget;
import org.hibernate.query.sqm.tree.spi.expression.SqmCoalesce;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollation;
import org.hibernate.query.sqm.tree.spi.expression.SqmCollectionSize;
import org.hibernate.query.sqm.tree.spi.expression.SqmDistinct;
import org.hibernate.query.sqm.tree.spi.expression.SqmDurationUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmEnumLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmEvery;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmExtractUnit;
import org.hibernate.query.sqm.tree.spi.expression.SqmFieldLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmFormat;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmHqlNumericLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralEmbeddableType;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteralEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmModifiedSubQueryExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmNamedParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmOrderedSetAggregateFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.expression.SqmOverflow;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameterizedEntityType;
import org.hibernate.query.sqm.tree.spi.expression.SqmPositionalParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmSetReturningFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmStar;
import org.hibernate.query.sqm.tree.spi.expression.SqmSummarization;
import org.hibernate.query.sqm.tree.spi.expression.SqmToDuration;
import org.hibernate.query.sqm.tree.spi.expression.SqmTrimSpecification;
import org.hibernate.query.sqm.tree.spi.expression.SqmTuple;
import org.hibernate.query.sqm.tree.spi.expression.SqmUnaryOperation;
import org.hibernate.query.sqm.tree.spi.expression.SqmWindow;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCrossJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCteJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmDerivedJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmEntityJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.insert.SqmConflictClause;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertValuesStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmValues;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBetweenPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmBooleanExpressionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmComparisonPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmEmptinessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmExistsPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmGroupedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInListPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmInSubQueryPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmJunctionPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmLikePredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmMemberOfPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNegatedPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmNullnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmTruthnessPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmWhereClause;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation;
import org.hibernate.query.sqm.tree.spi.select.SqmJpaCompoundSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmOrderByClause;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectQuery;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmSortSpecification;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;
import org.hibernate.query.sqm.tree.spi.update.SqmAssignment;
import org.hibernate.query.sqm.tree.spi.update.SqmSetClause;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;

/**
 * Base support for an SQM walker
 *
 * @author Steve Ebersole
 */
public abstract class BaseSemanticQueryWalker implements SemanticQueryWalker<Object> {

	@Override
	public Object visitSelectStatement(SqmSelectStatement<?> statement) {
		visitCteContainer( statement );
		visitQueryPart( statement.getQueryPart() );
		return statement;
	}

	@Override
	public Object visitUpdateStatement(SqmUpdateStatement<?> statement) {
		visitCteContainer( statement );
		statement.getTarget().accept( this );
		visitSetClause( statement.getSetClause() );
		visitWhereClause( statement.getWhereClause() );
		return statement;
	}

	@Override
	public Object visitSetClause(SqmSetClause setClause) {
		if ( setClause != null ) {
			for ( var assignment : setClause.getAssignments() ) {
				visitAssignment( assignment );
			}
		}
		return setClause;
	}

	@Override
	public Object visitAssignment(SqmAssignment<?> assignment) {
		assignment.getTargetPath().accept( this );
		assignment.getValue().accept( this );
		return assignment;
	}

	@Override
	public Object visitInsertSelectStatement(SqmInsertSelectStatement<?> statement) {
		visitCteContainer( statement );
		statement.getTarget().accept( this );
		for ( var stateField : statement.getInsertionTargetPaths() ) {
			stateField.accept( this );
		}
		statement.getSelectQueryPart().accept( this );
		final var conflictClause = statement.getConflictClause();
		if ( conflictClause != null ) {
			visitConflictClause( conflictClause );
		}
		return statement;
	}

	@Override
	public Object visitInsertValuesStatement(SqmInsertValuesStatement<?> statement) {
		visitCteContainer( statement );
		statement.getTarget().accept( this );
		for ( var stateField : statement.getInsertionTargetPaths() ) {
			stateField.accept( this );
		}
		for ( var sqmValues : statement.getValuesList() ) {
			visitValues( sqmValues );
		}
		final var conflictClause = statement.getConflictClause();
		if ( conflictClause != null ) {
			visitConflictClause( conflictClause );
		}
		return statement;
	}

	@Override
	public Object visitConflictClause(SqmConflictClause<?> sqmConflictClause) {
		final var updateAction = sqmConflictClause.getConflictAction();
		for ( var stateField : sqmConflictClause.getConstraintPaths() ) {
			stateField.accept( this );
		}
		if ( updateAction != null ) {
			visitSetClause( updateAction.getSetClause() );
			final SqmWhereClause whereClause = updateAction.getWhereClause();
			if ( whereClause != null ) {
				visitWhereClause( whereClause );
			}
		}
		return sqmConflictClause;
	}

	@Override
	public Object visitDeleteStatement(SqmDeleteStatement<?> statement) {
		visitCteContainer( statement );
		statement.getTarget().accept( this );
		visitWhereClause( statement.getWhereClause() );
		return statement;
	}

	@Override
	public Object visitCteStatement(SqmCteStatement<?> sqmCteStatement) {
		visitSelectQuery( sqmCteStatement.getCteDefinition() );
		return sqmCteStatement;
	}

	protected void visitSelectQuery(SqmSelectQuery<?> selectQuery) {
		if ( selectQuery instanceof SqmSelectStatement<?> statement ) {
			visitSelectStatement( statement );
		}
		else if ( selectQuery instanceof SqmSubQuery<?> subquery ) {
			visitSubQueryExpression( subquery );
		}
		else {
			throw new AssertionFailure( "Unrecognized SQM select query type" );
		}
	}

	@Override
	public Object visitCteContainer(SqmCteContainer consumer) {
		for ( var cteStatement : consumer.getCteStatements() ) {
			cteStatement.accept( this );
		}

		return consumer;
	}

	@Nullable
	public Object visitQueryPart(SqmQueryPart<?> queryPart) {
		return queryPart.accept( this );
	}

	@Override
	public Object visitQueryGroup(SqmQueryGroup<?> queryGroup) {
		for ( var queryPart : queryGroup.getQueryParts() ) {
			queryPart.accept( this );
		}
		visitOrderByClause( queryGroup.getOrderByClause() );
		visitOffsetExpression( queryGroup.getOffsetExpression() );
		visitFetchExpression( queryGroup.getFetchExpression() );
		return queryGroup;
	}

	@Override
	public Object visitQuerySpec(SqmQuerySpec<?> querySpec) {
		visitFromClause( querySpec.getFromClause() );
		visitSelectClause( querySpec.getSelectClause() );
		visitWhereClause( querySpec.getWhereClause() );
		visitGroupByClause( querySpec.getGroupByClauseExpressions() );
		visitHavingClause( querySpec.getHavingClausePredicate() );
		visitOrderByClause( querySpec.getOrderByClause() );
		visitOffsetExpression( querySpec.getOffsetExpression() );
		visitFetchExpression( querySpec.getFetchExpression() );
		return querySpec;
	}

	@Override
	public Object visitFromClause(SqmFromClause fromClause) {
		fromClause.visitRoots( this::consumeFromClauseRoot );
		return fromClause;
	}

	protected void consumeFromClauseRoot(SqmRoot<?> sqmRoot) {
		if ( sqmRoot instanceof SqmDerivedRoot<?> derivedRoot ) {
			derivedRoot.getQueryPart().accept( this );
		}
		else if ( sqmRoot instanceof SqmFunctionRoot<?> functionRoot ) {
			functionRoot.getFunction().accept( this );
		}
		consumeJoins( sqmRoot );
	}

	private void consumeJoins(SqmRoot<?> sqmRoot) {
		if ( sqmRoot.getOrderedJoins() == null ) {
			consumeExplicitJoins( sqmRoot );
		}
		else {
			for ( var join : sqmRoot.getOrderedJoins() ) {
				consumeExplicitJoin( join, false );
			}
		}
	}

	protected void consumeExplicitJoins(SqmFrom<?, ?> sqmFrom) {
		for ( var join : sqmFrom.getDeclaredJoins() ) {
			consumeExplicitJoin( join, true );
		}
		final var sqmTreats = sqmFrom.getSqmTreats();
		if ( !sqmTreats.isEmpty() ) {
			for ( var sqmTreat : sqmTreats ) {
				consumeTreat( sqmTreat );
			}
		}
	}

	protected void consumeTreat(SqmFrom<?, ?> sqmTreat) {
		consumeExplicitJoins( sqmTreat );
	}

	protected void consumeExplicitJoin(
			SqmJoin<?, ?> sqmJoin,
			boolean transitive) {
		if ( sqmJoin instanceof SqmAttributeJoin<?, ?> join ) {
			consumeAttributeJoin( join, transitive );
		}
		else if ( sqmJoin instanceof SqmCrossJoin<?, ?> crossJoin ) {
			consumeCrossJoin( crossJoin, transitive );
		}
		else if ( sqmJoin instanceof SqmEntityJoin<?,?> entityJoin ) {
			consumeEntityJoin( entityJoin, transitive );
		}
		else if ( sqmJoin instanceof SqmDerivedJoin<?> derivedJoin ) {
			consumeDerivedJoin( derivedJoin, transitive );
		}
		else if ( sqmJoin instanceof SqmFunctionJoin<?> functionJoin ) {
			consumeFunctionJoin( functionJoin, transitive );
		}
		else if ( sqmJoin instanceof SqmCteJoin<?> cteJoin ) {
			consumeCteJoin( cteJoin, transitive );
		}
		else if ( sqmJoin instanceof SqmPluralPartJoin<?, ?> pluralPartJoin ) {
			consumePluralPartJoin( pluralPartJoin, transitive );
		}
		else {
			throw new InterpretationException( null, "Could not visit SqmJoin [" + sqmJoin.getNavigablePath() + "] of type [" + sqmJoin.getClass().getName() + "]" );
		}
	}

	protected void consumeAttributeJoin(SqmAttributeJoin<?, ?> sqmJoin, boolean transitive) {
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumeCrossJoin(SqmCrossJoin<?, ?> sqmJoin, boolean transitive) {
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumeEntityJoin(SqmEntityJoin<?,?> sqmJoin, boolean transitive) {
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumeDerivedJoin(SqmDerivedJoin<?> sqmJoin, boolean transitive) {
		sqmJoin.getQueryPart().accept( this );
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumeFunctionJoin(SqmFunctionJoin<?> sqmJoin, boolean transitive) {
		sqmJoin.getFunction().accept( this );
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumeCteJoin(SqmCteJoin<?> sqmJoin, boolean transitive) {
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	protected void consumePluralPartJoin(SqmPluralPartJoin<?, ?> sqmJoin, boolean transitive) {
		if ( sqmJoin.getJoinPredicate() != null ) {
			sqmJoin.getJoinPredicate().accept( this );
		}
		if ( transitive ) {
			consumeExplicitJoins( sqmJoin );
		}
	}

	@Override
	public Object visitRootPath(SqmRoot<?> sqmRoot) {
		return sqmRoot;
	}

	@Override
	public Object visitRootDerived(SqmDerivedRoot<?> sqmRoot) {
		return sqmRoot;
	}

	@Override
	public Object visitRootFunction(SqmFunctionRoot<?> sqmRoot) {
		return sqmRoot;
	}

	@Override
	public Object visitRootCte(SqmCteRoot<?> sqmRoot) {
		return sqmRoot;
	}

	@Override
	public Object visitCrossJoin(SqmCrossJoin<?, ?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitPluralPartJoin(SqmPluralPartJoin<?, ?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitQualifiedEntityJoin(SqmEntityJoin<?,?> joinedFromElement) {
		return joinedFromElement;
	}



	@Override
	public Object visitQualifiedAttributeJoin(SqmAttributeJoin<?,?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitQualifiedDerivedJoin(SqmDerivedJoin<?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitQualifiedFunctionJoin(SqmFunctionJoin<?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitQualifiedCteJoin(SqmCteJoin<?> joinedFromElement) {
		return joinedFromElement;
	}

	@Override
	public Object visitBasicValuedPath(SqmBasicValuedSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitEmbeddableValuedPath(SqmEmbeddedValuedSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitAnyValuedValuedPath(SqmAnyValuedSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitNonAggregatedCompositeValuedPath(NonAggregatedCompositeSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitEntityValuedPath(SqmEntityValuedSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitPluralValuedPath(SqmPluralValuedSimplePath<?> path) {
		return path;
	}

	@Override
	public Object visitFkExpression(SqmFkExpression<?> fkExpression) {
		return fkExpression;
	}

	@Override
	public Object visitDiscriminatorPath(DiscriminatorSqmPath<?> path) {
		return path;
	}

	@Override
	public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
		return path;
	}

	@Override
	public Object visitElementAggregateFunction(SqmElementAggregateFunction<?> path) {
		return path;
	}

	@Override
	public Object visitIndexAggregateFunction(SqmIndexAggregateFunction<?> path) {
		return path;
	}

	@Override
	public Object visitFunctionPath(SqmFunctionPath<?> functionPath) {
		visitFunction( functionPath.getFunction() );
		return functionPath;
	}

	@Override
	public Object visitCorrelation(SqmCorrelation<?, ?> correlation) {
		return correlation;
	}

	@Override
	public Object visitSelectClause(SqmSelectClause selectClause) {
		if ( selectClause.getSelections().isEmpty() ) {
			return null;
		}

		// todo (6.0) : add the ability for certain SqlSelections to be sort of "implicit"...
		//		- they do not get rendered into the SQL, but do have a SqlReader
		//
		// this is useful in 2 specific:
		///		1) literals : no need to even send those to the database - we could
		//			just have the SqlSelectionReader return us back the literal value
		//		2) `EmptySqlSelection` : if this ends up being important at all..
		selectClause.getSelections().forEach( this::visitSelection );
		return selectClause;
	}

	@Override
	public Object visitSelection(SqmSelection<?> selection) {
		selection.getSelectableNode().accept( this );
		return selection;
	}

	@Override
	public Object visitJpaCompoundSelection(SqmJpaCompoundSelection<?> selection) {
		for ( var selectionItem : selection.getSelectionItems() ) {
			selectionItem.accept( this );
		}
		return selection;
	}

	@Override
	public Object visitValues(SqmValues values) {
		for ( var expression : values.getExpressions() ) {
			expression.accept( this );
		}
		return values;
	}

	@Override
	public Object visitWhereClause(@Nullable SqmWhereClause whereClause) {
		if ( whereClause == null || whereClause.getPredicate() == null ) {
			return null;
		}

		whereClause.getPredicate().accept( this );
		return whereClause;
	}

	@Override
	public Object visitGroupedPredicate(SqmGroupedPredicate predicate) {
		predicate.getSubPredicate().accept( this );
		return predicate;
	}

	@Override
	public Object visitJunctionPredicate(SqmJunctionPredicate predicate) {
		for ( var subPredicate : predicate.getPredicates() ) {
			subPredicate.accept( this );
		}
		return predicate;
	}

	@Override
	public Object visitComparisonPredicate(SqmComparisonPredicate predicate) {
		predicate.getLeftHandExpression().accept( this );
		predicate.getRightHandExpression().accept( this );
		return predicate;
	}

	@Override
	public Object visitIsEmptyPredicate(SqmEmptinessPredicate predicate) {
		predicate.getPluralPath().accept( this );
		return predicate;
	}

	@Override
	public Object visitIsNullPredicate(SqmNullnessPredicate predicate) {
		predicate.getExpression().accept( this );
		return predicate;
	}

	@Override
	public Object visitIsTruePredicate(SqmTruthnessPredicate predicate) {
		predicate.getExpression().accept( this );
		return predicate;
	}

	@Override
	public Object visitBetweenPredicate(SqmBetweenPredicate predicate) {
		predicate.getExpression().accept( this );
		predicate.getLowerBound().accept( this );
		predicate.getUpperBound().accept( this );
		return predicate;
	}

	@Override
	public Object visitLikePredicate(SqmLikePredicate predicate) {
		predicate.getMatchExpression().accept( this );
		predicate.getPattern().accept( this );
		if ( predicate.getEscapeCharacter() != null ) {
			predicate.getEscapeCharacter().accept( this );
		}
		return predicate;
	}

	@Override
	public Object visitMemberOfPredicate(SqmMemberOfPredicate predicate) {
		predicate.getLeftHandExpression().accept( this );
		predicate.getPluralPath().accept( this );
		return predicate;
	}

	@Override
	public Object visitNegatedPredicate(SqmNegatedPredicate predicate) {
		predicate.getWrappedPredicate().accept( this );
		return predicate;
	}

	@Override
	public Object visitInListPredicate(SqmInListPredicate<?> predicate) {
		predicate.getTestExpression().accept( this );
		for ( var expression : predicate.getListExpressions() ) {
			expression.accept( this );
		}
		return predicate;
	}

	@Override
	public Object visitInSubQueryPredicate(SqmInSubQueryPredicate<?> predicate) {
		predicate.getTestExpression().accept( this );
		predicate.getSubQueryExpression().accept( this );
		return predicate;
	}

	@Override
	public Object visitBooleanExpressionPredicate(SqmBooleanExpressionPredicate predicate) {
		predicate.getBooleanExpression().accept( this );
		return predicate;
	}

	@Override
	public Object visitExistsPredicate(SqmExistsPredicate predicate) {
		predicate.getExpression().accept( this );
		return predicate;
	}

	@Override
	@Nullable
	public Object visitOrderByClause(@Nullable SqmOrderByClause orderByClause) {
		if ( orderByClause == null ) {
			return null;
		}

		if ( orderByClause.getSortSpecifications() != null ) {
			for ( var sortSpecification : orderByClause.getSortSpecifications() ) {
				visitSortSpecification( sortSpecification );
			}
		}
		return orderByClause;
	}

	@Override
	public Object visitSortSpecification(SqmSortSpecification sortSpecification) {
		final var sortExpression = sortSpecification.getSortExpression();
		// A reference to an item of the select list is visited along with the select list
		if ( !( sortExpression instanceof SqmAliasedNodeRef ) ) {
			sortExpression.accept( this );
		}
		return sortSpecification;
	}

	@Override
	@Nullable
	public Object visitOffsetExpression(@Nullable SqmExpression<?> expression) {
		if ( expression == null ) {
			return null;
		}

		return expression.accept( this );
	}

	@Override
	public Object visitGroupByClause(List<SqmExpression<?>> groupByClauseExpressions) {
		if ( groupByClauseExpressions != null ) {
			for ( var expression : groupByClauseExpressions ) {
				// A reference to an item of the select list is visited along with the select list
				if ( !( expression instanceof SqmAliasedNodeRef ) ) {
					expression.accept( this );
				}
			}
		}
		return groupByClauseExpressions;
	}

	@Override
	@Nullable
	public Object visitHavingClause(@Nullable SqmPredicate sqmPredicate) {
		if ( sqmPredicate == null ) {
			return null;
		}
		return sqmPredicate.accept( this );
	}

	@Override
	@Nullable
	public Object visitFetchExpression(@Nullable SqmExpression<?> expression) {
		if ( expression == null ) {
			return null;
		}

		return expression.accept( this );
	}

	@Override
	public Object visitPositionalParameterExpression(SqmPositionalParameter<?> expression) {
		return expression;
	}

	@Override
	public Object visitNamedParameterExpression(SqmNamedParameter<?> expression) {
		return expression;
	}

	@Override
	public Object visitJpaCriteriaParameter(JpaCriteriaParameter<?> expression) {
		return expression;
	}

	@Override
	public Object visitEntityTypeLiteralExpression(SqmLiteralEntityType<?> expression) {
		return expression;
	}

	@Override
	public Object visitEmbeddableTypeLiteralExpression(SqmLiteralEmbeddableType<?> expression) {
		return expression;
	}

	@Override
	public Object visitAnyDiscriminatorTypeExpression(AnyDiscriminatorSqmPath<?> expression) {
		return expression;
	}

	@Override
	public Object visitAnyDiscriminatorTypeValueExpression(SqmAnyDiscriminatorValue<?> expression) {
		return expression;
	}

	@Override
	public Object visitParameterizedEntityTypeExpression(SqmParameterizedEntityType<?> expression) {
		expression.getDiscriminatorSource().accept( this );
		return expression;
	}

	@Override
	public Object visitUnaryOperationExpression(SqmUnaryOperation<?> sqmExpression) {
		sqmExpression.getOperand().accept( this );
		return sqmExpression;
	}

	@Override
	public Object visitFunction(SqmFunction<?> sqmFunction) {
		for ( var argument : sqmFunction.getArguments() ) {
			argument.accept( this );
		}
		if ( sqmFunction instanceof SqmAggregateFunction<?> sqmAggregateFunction ) {
			final var filter = sqmAggregateFunction.getFilter();
			if ( filter != null ) {
				filter.accept( this );
			}
			if ( sqmFunction instanceof SqmOrderedSetAggregateFunction<?> sqmOrderedSetAggregateFunction ) {
				visitOrderByClause( sqmOrderedSetAggregateFunction.getWithinGroup() );
			}
		}
		return sqmFunction;
	}

	@Override
	public Object visitSetReturningFunction(SqmSetReturningFunction<?> sqmFunction) {
		for ( var argument : sqmFunction.getArguments() ) {
			argument.accept( this );
		}
		return sqmFunction;
	}

	@Override
	@Nullable
	public Object visitModifiedSubQueryExpression(SqmModifiedSubQueryExpression<?> expression) {
		return expression.getSubQuery().accept( this );
	}

	@Override
	public Object visitExtractUnit(SqmExtractUnit<?> extractUnit) {
		return extractUnit;
	}

	@Override
	public Object visitFormat(SqmFormat sqmFormat) {
		return sqmFormat;
	}

	@Override
	public Object visitCastTarget(SqmCastTarget<?> castTarget) {
		return castTarget;
	}

	@Override
	public Object visitCoalesce(SqmCoalesce<?> sqmCoalesce) {
		sqmCoalesce.getArguments().forEach( e -> e.accept( this ) );
		return sqmCoalesce;
	}

	@Override
	public Object visitToDuration(SqmToDuration<?> toDuration) {
		toDuration.getMagnitude().accept( this );
		toDuration.getUnit().accept( this );
		return toDuration;
	}

	@Override
	public Object visitTrimSpecification(SqmTrimSpecification trimSpecification) {
		return trimSpecification;
	}

	@Override
	public Object visitDistinct(SqmDistinct<?> distinct) {
		distinct.getExpression().accept( this );
		return distinct;
	}

	@Override
	public Object visitStar(SqmStar sqmStar) {
		return sqmStar;
	}

	@Override
	public Object visitOver(SqmOver<?> over) {
		over.getExpression().accept( this );
		over.getWindow().accept( this );
		return over;
	}

	@Override
	public Object visitWindow(SqmWindow window) {
		for ( var partition : window.getPartitions() ) {
			partition.accept( this );
		}
		for ( var sqmSortSpecification : window.getOrderList() ) {
			visitSortSpecification( sqmSortSpecification );
		}
		if ( window.getStartExpression() != null ) {
			window.getStartExpression().accept( this );
		}
		if ( window.getEndExpression() != null ) {
			window.getEndExpression().accept( this );
		}
		return window;
	}

	@Override
	public Object visitOverflow(SqmOverflow<?> sqmOverflow) {
		sqmOverflow.getSeparatorExpression().accept( this );
		if ( sqmOverflow.getFillerExpression() != null ) {
			sqmOverflow.getFillerExpression().accept( this );
		}
		return sqmOverflow;
	}
// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// expressions


	@Override
	public Object visitTreatedPath(SqmTreatedPath<?, ?> sqmTreatedPath) {
		return sqmTreatedPath;
	}

	@Override
	public Object visitPluralAttributeSizeFunction(SqmCollectionSize function) {
		function.getPluralPath().accept( this );
		return function;
	}

	@Override
	public Object visitMapEntryFunction(SqmMapEntryReference<?, ?> binding) {
		binding.getMapPath().accept( this );
		return binding;
	}

	@Override
	public Object visitLiteral(SqmLiteral<?> literal) {
		return literal;
	}

	@Override
	public <N extends Number> Object visitHqlNumericLiteral(SqmHqlNumericLiteral<N> numericLiteral) {
		return numericLiteral;
	}

	@Override
	public Object visitTuple(SqmTuple<?> sqmTuple) {
		sqmTuple.getGroupedExpressions().forEach( e -> e.accept( this ) );
		return sqmTuple;
	}

	@Override
	public Object visitCollation(SqmCollation sqmCollate) {
		return sqmCollate;
	}

	@Override
	public Object visitBinaryArithmeticExpression(SqmBinaryArithmetic<?> expression) {
		expression.getLeftHandOperand().accept( this );
		expression.getRightHandOperand().accept( this );
		return expression;
	}

	public Object visitByUnit(SqmByUnit byUnit) {
		byUnit.getDuration().accept( this );
		byUnit.getUnit().accept( this );
		return byUnit;
	}

	@Override
	public Object visitDurationUnit(SqmDurationUnit<?> durationUnit) {
		return durationUnit;
	}

	@Override
	public Object visitSubQueryExpression(SqmSubQuery<?> expression) {
		visitCteContainer( expression );
		expression.getQueryPart().accept( this );
		return expression;
	}

	@Override
	public Object visitSimpleCaseExpression(SqmCaseSimple<?,?> expression) {
		expression.getFixture().accept( this );
		for ( var whenFragment : expression.getWhenFragments() ) {
			whenFragment.getCheckValue().accept( this );
			whenFragment.getResult().accept( this );
		}
		if ( expression.getOtherwise() != null ) {
			expression.getOtherwise().accept( this );
		}
		return expression;
	}

	@Override
	public Object visitAny(SqmAny<?> sqmAny) {
		sqmAny.getSubquery().accept( this );
		return sqmAny;
	}

	@Override
	public Object visitEvery(SqmEvery<?> sqmEvery) {
		sqmEvery.getSubquery().accept( this );
		return sqmEvery;
	}

	@Override
	public Object visitSummarization(SqmSummarization<?> sqmSummarization) {
		sqmSummarization.getGroupings().forEach( e -> e.accept( this ) );
		return sqmSummarization;
	}

	@Override
	public Object visitSearchedCaseExpression(SqmCaseSearched<?> expression) {
		for ( var whenFragment : expression.getWhenFragments() ) {
			whenFragment.getPredicate().accept( this );
			whenFragment.getResult().accept( this );
		}
		if ( expression.getOtherwise() != null ) {
			expression.getOtherwise().accept( this );
		}
		return expression;
	}

	@Override
	public Object visitDynamicInstantiation(SqmDynamicInstantiation<?> sqmDynamicInstantiation) {
		for ( var arg : sqmDynamicInstantiation.getArguments() ) {
			arg.getSelectableNode().accept( this );
		}
		return sqmDynamicInstantiation;
	}


	@Override
	public Object visitFullyQualifiedClass(Class<?> namedClass) {
		throw new UnsupportedOperationException( "Not supported" );
	}

	@Override
	public Object visitEnumLiteral(SqmEnumLiteral<?> sqmEnumLiteral) {
		return sqmEnumLiteral;
	}

	@Override
	public Object visitFieldLiteral(SqmFieldLiteral<?> sqmFieldLiteral) {
		return sqmFieldLiteral;
	}

	@Override
	public Object visitAsWrapperExpression(AsWrapperSqmExpression<?> expression) {
		expression.getExpression().accept( this );
		return expression;
	}

	@Override
	public Object visitNamedExpression(SqmNamedExpression<?> expression) {
		expression.getExpression().accept( this );
		return expression;
	}
}
