package org.hibernate.query.internal;

import org.hibernate.HibernateException;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertValuesStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.ast.internal.encryption.EncryptionPlan;

/// Bulk mutations bypass tenant id generation. A statement binds just one
/// tenant's keys, so every inserted row must belong to that tenant.
final class TenantEncryptionValidation {
	private TenantEncryptionValidation() {
	}

	static void validate(
			SqmDmlStatement<?> statement,
			DomainParameterXref xref,
			DomainQueryExecutionContext execution
	) {
		final var factory = execution.getSession().getFactory();
		final var target = statement.getTarget();
		final boolean polymorphic = statement instanceof SqmUpdateStatement<?>;
		final var plan = factory.getExtension( EncryptionPlan.class );
		if ( plan == null || !plan.requiresTenantValidation( target.getEntityName(), polymorphic ) ) {
			return;
		}
		final var entity = factory.getMappingMetamodel().getEntityDescriptor( target.getEntityName() );
		final var tenant = entity.getTenantIdMapping().getTenantIdPart();
		if ( statement instanceof SqmUpdateStatement<?> update ) {
			for ( var assignment : update.getSetClause().getAssignments() ) {
				if ( isTenant( assignment.getTargetPath(), target, entity, tenant ) ) {
					throw new HibernateException( "Cannot change the tenant of a row with tenant-specific encryption" );
				}
			}
		}
		else if ( statement instanceof SqmInsertStatement<?> insert ) {
			final var conflict = insert.getConflictClause();
			if ( conflict != null && conflict.getConflictAction() != null ) {
				throw new HibernateException( "Cannot use 'on conflict do update' with tenant-specific encryption" );
			}
			final var paths = insert.getInsertionTargetPaths();
			for ( int i = 0; i < paths.size(); i++ ) {
				if ( isTenant( paths.get( i ), target, entity, tenant ) ) {
					if ( insert instanceof SqmInsertValuesStatement<?> values ) {
						for ( var row : values.getValuesList() ) {
							checkTenant( row.getExpressions().get( i ), xref, execution );
						}
					}
					else if ( insert instanceof SqmInsertSelectStatement<?> select ) {
						checkSelection( select.getSelectQueryPart(), i, xref, execution );
					}
					return;
				}
			}
			throw new HibernateException( "A bulk insert with tenant-specific encryption must specify the @TenantId attribute" );
		}
	}

	private static boolean isTenant(
			SqmPath<?> path,
			SqmPath<?> target,
			EntityPersister entity,
			ModelPart tenant
	) {
		final var name = path.getNavigablePath().relativize( target.getNavigablePath() );
		return name != null && entity.findByPath( name ) == tenant;
	}

	private static void checkSelection(
			SqmQueryPart<?> query,
			int index,
			DomainParameterXref xref,
			DomainQueryExecutionContext execution
	) {
		if ( query instanceof SqmQueryGroup<?> group ) {
			for ( var part : group.getQueryParts() ) {
				checkSelection( part, index, xref, execution );
			}
		}
		else {
			checkTenant( query.getFirstQuerySpec().getSelectClause().getSelectionItems().get( index ), xref, execution );
		}
	}

	private static void checkTenant(
			SqmSelectableNode<?> expression,
			DomainParameterXref xref,
			DomainQueryExecutionContext execution
	) {
		final var session = execution.getSession();
		final var value = expression instanceof SqmLiteral<?> literal ? literal.getLiteralValue()
				: expression instanceof SqmParameter<?> param
						? execution.getQueryParameterBindings().getBinding( xref.getQueryParameter( param ) ).getBindValue()
						: null;
		final var type = session.getFactory().getTenantIdentifierJavaType();
		final var tenant = value == null ? null : type.coerceOrNull( value );
		if ( tenant == null || !type.areEqual( tenant, session.getTenantIdentifierValue() ) ) {
			throw new HibernateException( "A bulk insert with tenant-specific encryption requires the session tenant id as a literal or parameter" );
		}
	}
}
