package org.hibernate.query.sqm.mutation.internal.cte;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SoftDeleteMapping;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.matchingIdColumn;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.softDeleteTargets;

/**
 * Specialized CteDeleteHandler for soft-delete handling
 *
 * @author Steve Ebersole
 */
public class CteSoftDeleteHandler extends CteDeleteHandler {
	protected CteSoftDeleteHandler(
			CteTable cteTable,
			SqmDeleteStatement<?> sqmDeleteStatement,
			DomainParameterXref domainParameterXref,
			CteMutationStrategy strategy,
			SessionFactoryImplementor sessionFactory,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		super( cteTable, sqmDeleteStatement, domainParameterXref, strategy, sessionFactory, context, firstJdbcParameterBindingsConsumer );
	}

	@Override
	protected void applyDmlOperations(
			CteContainer statement,
			CteStatement idSelectCte,
			SessionFactoryImplementor factory,
			TableGroup updatingTableGroup) {
		for ( var target : softDeleteTargets( getEntityDescriptor() ) ) {
			addSoftDeleteCte( statement, idSelectCte, factory, updatingTableGroup, target );
		}
	}

	private void addSoftDeleteCte(
			CteContainer statement,
			CteStatement idSelectCte,
			SessionFactoryImplementor factory,
			TableGroup updatingTableGroup,
			EntityMappingType entityDescriptor) {
		final SoftDeleteMapping softDeleteMapping = entityDescriptor.getSoftDeleteMapping();
		final TableDetails softDeleteTable = entityDescriptor.getSoftDeleteTableDetails();
		final CteTable dmlResultCte = new CteTable(
				getCteTableName( softDeleteTable.getTableName() ),
				idSelectCte.getCteTable().getCteColumns()
		);
		final TableReference updatingTableReference = updatingTableGroup.getTableReference(
				updatingTableGroup.getNavigablePath(),
				softDeleteTable.getTableName(),
				true
		);
		final NamedTableReference dmlTableReference = resolveUnionTableReference(
				updatingTableReference,
				softDeleteTable.getTableName()
		);

		final List<ColumnReference> columnReferences = new ArrayList<>( idSelectCte.getCteTable().getCteColumns().size() );
		final TableDetails.KeyDetails keyDetails = softDeleteTable.getKeyDetails();
		keyDetails.forEachKeyColumn( (position, selectable) ->
				columnReferences.add( matchingIdColumn( dmlTableReference, selectable ) ) );

		final Assignment assignment = softDeleteMapping.createSoftDeleteAssignment( dmlTableReference );
		final MutationStatement dmlStatement = new UpdateStatement(
				dmlTableReference,
				Collections.singletonList( assignment ),
				createIdSubQueryPredicate( columnReferences, idSelectCte, factory ),
				columnReferences
		);
		statement.addCteStatement( new CteStatement( dmlResultCte, dmlStatement ) );
	}
}
