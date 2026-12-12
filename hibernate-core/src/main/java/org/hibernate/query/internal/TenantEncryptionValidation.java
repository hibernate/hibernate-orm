package org.hibernate.query.internal;

import org.hibernate.HibernateException;
import org.hibernate.metamodel.mapping.AttributeMapping;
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
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;

import static org.hibernate.binder.internal.TenantIdBinder.FILTER_NAME;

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
		if ( !factory.getDefinedFilterNames().contains( FILTER_NAME ) ) {
			return;
		}
		final var target = statement.getTarget();
		final var entity = factory.getMappingMetamodel().getEntityDescriptor( target.getEntityName() );
		final var mapping = entity.getTenantIdMapping();
		if ( mapping == null || !hasEncryptedAttribute( entity ) ) {
			return;
		}
		final var tenant = mapping.getAttributeMapping();
		if ( statement instanceof SqmUpdateStatement<?> update ) {
			for ( var assignment : update.getSetClause().getAssignments() ) {
				if ( tenant != null && isTenant( assignment.getTargetPath(), target, entity, tenant ) ) {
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
				if ( tenant != null && isTenant( paths.get( i ), target, entity, tenant ) ) {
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

	private static boolean hasEncryptedAttribute(EntityPersister entity) {
		final boolean[] encrypted = { false };
		entity.forEachSelectable( (i, column) -> {
			if ( column.getValueTransformer() instanceof EncryptionTransformer ) {
				encrypted[0] = true;
			}
		} );
		return encrypted[0];
	}

	private static boolean isTenant(
			SqmPath<?> path,
			SqmPath<?> target,
			EntityPersister entity,
			AttributeMapping tenant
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
		if ( value == null || !session.getFactory().getTenantIdentifierJavaType().areEqual( value, session.getTenantIdentifierValue() ) ) {
			throw new HibernateException( "A bulk insert with tenant-specific encryption requires the session tenant id as a literal or parameter" );
		}
	}
}
