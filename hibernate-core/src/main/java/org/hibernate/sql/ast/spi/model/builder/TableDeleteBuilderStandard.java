package org.hibernate.sql.ast.spi.model.builder;

import org.hibernate.HibernateException;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.spi.mutation.MutationTarget;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.TableMapping;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TableDelete;
import org.hibernate.sql.ast.spi.model.TableDeleteCustomSql;
import org.hibernate.sql.ast.spi.model.TableDeleteStandard;
import org.hibernate.sql.spi.mutation.jdbc.JdbcDeleteMutation;

/// Standard TableDeleteBuilder implementation used when
/// Hibernate generates the delete statement.
///
/// Used for -
/// * entity table deletes
/// * collection row deletes
/// * collection removals ("delete all")
///
/// @author Steve Ebersole
public class TableDeleteBuilderStandard
		extends AbstractRestrictedTableMutationBuilder<JdbcDeleteMutation, TableDelete>
		implements TableDeleteBuilder {
	private final TableMapping.MutationDetails mutationDetails;

	private String sqlComment;
	private String whereFragment;

	public TableDeleteBuilderStandard(
			MutationTarget mutationTarget,
			TableMapping table,
			SessionFactoryImplementor sessionFactory) {
		this(
				mutationTarget,
				new MutatingTableReference( table ),
				table.getDeleteDetails(),
				null,
				sessionFactory
		);
	}

	public TableDeleteBuilderStandard(
			MutationTarget mutationTarget,
			MutatingTableReference tableReference,
			SessionFactoryImplementor sessionFactory,
			String whereFragment) {
		this(
				mutationTarget,
				tableReference,
				tableReference.getTableMapping().getDeleteDetails(),
				whereFragment,
				sessionFactory
		);
	}

	public TableDeleteBuilderStandard(
			MutationTarget mutationTarget,
			MutatingTableReference tableReference,
			TableMapping.MutationDetails mutationDetails,
			String whereFragment,
			SessionFactoryImplementor sessionFactory) {
		super( MutationType.DELETE, mutationTarget, tableReference, sessionFactory );

		this.mutationDetails = mutationDetails;
		this.sqlComment = "delete for " + mutationTarget.getRolePath();
		this.whereFragment = whereFragment;
	}

	public String getSqlComment() {
		return sqlComment;
	}

	public void setSqlComment(String sqlComment) {
		this.sqlComment = sqlComment;
	}

	public String getWhereFragment() {
		return whereFragment;
	}

	@Override
	public void setWhere(String fragment) {
		if ( mutationDetails.getCustomSql() != null && fragment != null ) {
			throw new HibernateException(
					"Invalid attempt to apply where-restriction on top of custom sql-delete mapping : " +
							getMutationTarget().getNavigableRole().getFullPath()
			);
		}
	}

	@Override
	public void addWhereFragment(String fragment) {
		if ( mutationDetails.getCustomSql() != null && fragment != null ) {
			throw new HibernateException(
					"Invalid attempt to apply where-filter on top of custom sql-delete mapping : " +
							getMutationTarget().getNavigableRole().getFullPath()
			);
		}
		if ( fragment != null ) {
			whereFragment = whereFragment == null ? fragment : whereFragment + " and " + fragment;
		}
	}

	@Override
	public TableDelete buildMutation() {
		if ( mutationDetails.getCustomSql() != null ) {
			adjustCustomSqlTenantRestriction( mutationDetails, getParameters() );
			return new TableDeleteCustomSql(
					getMutatingTable(),
					mutationDetails,
					getMutationTarget(),
					sqlComment,
					getKeyRestrictionBindings(),
					getOptimisticLockBindings(),
					getParameters()
			);
		}

		return new TableDeleteStandard(
				getMutatingTable(),
				getMutationTarget(),
				sqlComment,
				getKeyRestrictionBindings(),
				getOptimisticLockBindings(),
				getParameters(),
				whereFragment
		);
	}

	@Override
	public boolean hasValueBindings() {
		return false;
	}
}
