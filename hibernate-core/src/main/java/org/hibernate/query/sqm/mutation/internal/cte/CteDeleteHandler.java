package org.hibernate.query.sqm.mutation.internal.cte;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedNameParser;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.internal.DeleteHandler;
import org.hibernate.query.sqm.mutation.internal.MultiTableSqmMutationConverter;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.createCollectionKeySubQuery;

/**
 * Bulk mutation delete handler that uses CTE and VALUES lists.
 *
 * @author Christian Beikov
 */
public class CteDeleteHandler extends AbstractCteMutationHandler implements DeleteHandler {
	private static final String DELETE_RESULT_TABLE_NAME_PREFIX = "delete_cte_";

	protected CteDeleteHandler(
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
	protected void addDmlCtes(
			CteContainer statement,
			CteStatement idSelectCte,
			MultiTableSqmMutationConverter sqmConverter,
			Map<SqmParameter<?>, List<JdbcParameter>> parameterResolutions,
			SessionFactoryImplementor factory) {
		final TableGroup mutatingTableGroup = sqmConverter.getMutatingTableGroup();
		final var entityDescriptor = (EntityMappingType) mutatingTableGroup.getModelPart();
		SqmMutationStrategyHelper.visitCollectionTables(
				entityDescriptor,
				pluralAttribute -> {
					// Skip deleting rows in collection tables if cascade delete is enabled
					if ( pluralAttribute.getSeparateCollectionTable() != null
						&& !pluralAttribute.getCollectionDescriptor().isCascadeDeleteEnabled() ) {
						// this collection has a separate collection table, meaning it is one of:
						//		1) element-collection
						//		2) many-to-many
						//		3) one-to many using a dedicated join-table
						//
						// in all of these cases, we should clean up the matching rows in the
						// collection table
						final String tableExpression = pluralAttribute.getSeparateCollectionTable();
						final NamedTableReference dmlTableReference = new NamedTableReference(
								tableExpression,
								DeleteStatement.DEFAULT_ALIAS,
								true
						);
						final var keyDescriptor = pluralAttribute.getKeyDescriptor();
						final int keyColumnCount = keyDescriptor.getJdbcTypeCount();
						final List<CteColumn> cteColumns = new ArrayList<>( keyColumnCount );
						final List<ColumnReference> columnReferences = new ArrayList<>( keyColumnCount );
						keyDescriptor.visitKeySelectables(
								(index, selectable) -> {
									cteColumns.add(
											new CteColumn(
													selectable.getSelectionExpression(),
													selectable.getJdbcMapping()
											)
									);
									columnReferences.add( new ColumnReference( dmlTableReference, selectable ) );
								}
						);
						final MutationStatement dmlStatement = new DeleteStatement(
								dmlTableReference,
								new InSubQueryPredicate(
										columnReferences.size() == 1
												? columnReferences.get( 0 )
												: new SqlTuple( columnReferences, null ),
										createCollectionKeySubQuery(
												pluralAttribute,
												entityDescriptor,
												createIdSubQuery( idSelectCte, null, factory )
										),
										false
								),
								columnReferences
						);
						statement.addCteStatement(
								new CteStatement(
										new CteTable( getCteTableName( pluralAttribute ), cteColumns ),
										dmlStatement
								)
						);
					}
				}
		);

		applyDmlOperations( statement, idSelectCte, factory, mutatingTableGroup );
	}

	protected void applyDmlOperations(
			CteContainer statement,
			CteStatement idSelectCte,
			SessionFactoryImplementor factory,
			TableGroup updatingTableGroup) {
		getEntityDescriptor().visitConstraintOrderedTables(
				(tableExpression, tableColumnsVisitationSupplier) -> {
					final String cteTableName = getCteTableName( tableExpression );
					if ( statement.getCteStatement( cteTableName ) != null ) {
						// Since secondary tables could appear multiple times, we have to skip duplicates
						return;
					}
					final CteTable dmlResultCte = new CteTable(
							cteTableName,
							idSelectCte.getCteTable().getCteColumns()
					);
					final TableReference updatingTableReference = updatingTableGroup.getTableReference(
							updatingTableGroup.getNavigablePath(),
							tableExpression,
							true
					);
					final NamedTableReference dmlTableReference = resolveUnionTableReference(
							updatingTableReference,
							tableExpression
					);
					final List<ColumnReference> columnReferences = new ArrayList<>( idSelectCte.getCteTable().getCteColumns().size() );
					tableColumnsVisitationSupplier.get().accept(
							(index, selectable) -> columnReferences.add(
									new ColumnReference(
											dmlTableReference,
											selectable
									)
							)
					);
					final MutationStatement dmlStatement = new DeleteStatement(
							dmlTableReference,
							createIdSubQueryPredicate( columnReferences, idSelectCte, factory ),
							columnReferences
					);
					statement.addCteStatement( new CteStatement( dmlResultCte, dmlStatement ) );
				}
		);
	}

	@Override
	protected String getCteTableName(String tableExpression) {
		final Dialect dialect = getSessionFactory().getJdbcServices().getDialect();
		if ( Identifier.isQuoted( tableExpression ) ) {
			tableExpression = QualifiedNameParser.INSTANCE.parse( tableExpression ).getObjectName().getText();
		}
		return Identifier.toIdentifier( DELETE_RESULT_TABLE_NAME_PREFIX + tableExpression ).render( dialect );
	}

	protected String getCteTableName(PluralAttributeMapping pluralAttribute) {
		final Dialect dialect = getSessionFactory().getJdbcServices().getDialect();
		final String hibernateEntityName = pluralAttribute.findContainingEntityMapping().getEntityName();
		final String jpaEntityName = getSessionFactory().getJpaMetamodel().entity( hibernateEntityName ).getName();
		return Identifier.toIdentifier(
				DELETE_RESULT_TABLE_NAME_PREFIX + jpaEntityName + "_" +
						pluralAttribute.getRootPathName().substring( hibernateEntityName.length() + 1 )
		).render( dialect );
	}
}
