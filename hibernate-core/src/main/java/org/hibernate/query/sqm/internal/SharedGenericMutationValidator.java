package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.Objects;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.QueryArgumentException;
import org.hibernate.query.SemanticException;
import org.hibernate.query.internal.QueryParameterBindingImpl;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.sqm.tree.spi.expression.JpaCriteriaParameter;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.type.internal.SharedGenericBasicType;
import org.hibernate.type.internal.SharedGenericJsonConverter;

/// Validates all concrete applications of a generic assignment before a mutation
/// plan can issue SQL. A predicate is not a guarantee of a narrower mutation plan.
///
/// @author Steve Ebersole
@Internal
public final class SharedGenericMutationValidator {
	private SharedGenericMutationValidator() {
	}

	public static void validate(
			SqmUpdateStatement<?> statement,
			DomainParameterXref parameters,
			QueryParameterBindings bindings,
			SharedSessionContractImplementor session
	) {
		final var target = session.getFactory().getMappingMetamodel()
				.getEntityDescriptor( statement.getTarget().getEntityName() );
		final var applications = new ArrayList<EntityMappingType>();
		applications.add( target );
		applications.addAll( target.getSubMappingTypes() );
		for ( var assignment : statement.getSetClause().getAssignments() ) {
			if ( !( assignment.getTargetPath().getLhs() instanceof SqmRoot<?> ) ) {
				continue;
			}
			final var name = assignment.getTargetPath().getReferencedPathSource().getPathName();
			final var targetAttribute = target.findAttributeMapping( name );
			final var targetGeneric = targetAttribute instanceof BasicValuedMapping basicTarget
					&& basicTarget.getJdbcMapping() instanceof SharedGenericBasicType<?> sharedTarget ? sharedTarget : null;
			for ( var application : applications ) {
				if ( application.isAbstract() ) {
					continue;
				}
				final var attribute = application.findAttributeMapping( name );
				if ( attribute instanceof BasicValuedMapping basic
						&& basic.getJdbcMapping() instanceof SharedGenericBasicType<?> generic ) {
					final var expression = assignment.getValue();
					final var domain = generic.getJavaTypeDescriptor();
					if ( expression instanceof SqmParameter<?> parameter ) {
						final var resolvedParameter = parameter instanceof JpaCriteriaParameter<?> criteriaParameter
								? parameters.getParameterResolutions().getJpaCriteriaParamResolutions()
										.get( criteriaParameter )
								: parameter;
						final var binding = bindings.getBinding( parameters.getQueryParameter( resolvedParameter ) );
						QueryParameterBindingImpl.validateGenericBinding( binding, generic );
						final var value = QueryParameterBindingImpl.getOriginalBindValue( binding );
						if ( !generic.acceptsDomainValue( value ) ) {
							throw new QueryArgumentException(
									"Bulk assignment to '" + application.getEntityName() + "." + name
											+ "' has an incompatible generic Java type",
									generic.expectedJavaType( value ),
									value
							);
						}
						validateJsonEncoding( targetGeneric, generic, value, true, true );
					}
					else if ( expression instanceof SqmLiteral<?> literal ) {
						if ( !generic.acceptsDomainValue( literal.getLiteralValue() ) ) {
							throw new SemanticException( "Bulk assignment to '" + application.getEntityName()
									+ "." + name + "' has an incompatible generic literal" );
						}
						validateJsonEncoding( targetGeneric, generic, literal.getLiteralValue(), true, false );
					}
					else {
						validateJsonEncoding( targetGeneric, generic, null, false, false );
						final var expressionType = expression.getJavaTypeDescriptor();
						if ( expressionType == null
								|| !domain.getJavaTypeClass().isAssignableFrom( expressionType.getJavaTypeClass() ) ) {
							throw new SemanticException( "Cannot prove a compatible generic Java type for bulk assignment to '"
									+ application.getEntityName() + "." + name + "'" );
						}
					}
				}
			}
		}
	}
	private static void validateJsonEncoding(
			SharedGenericBasicType<?> target,
			SharedGenericBasicType<?> application,
			Object value,
			boolean known,
			boolean parameter
	) {
		if ( target != null && target.getValueConverter() instanceof SharedGenericJsonConverter<?> targetView
				&& application.getValueConverter() instanceof SharedGenericJsonConverter<?> applicationView
				&& !targetView.sameView( applicationView )
				&& ( !known || !Objects.equals(
						target.convertToRelationalValue( value ),
						application.convertToRelationalValue( value )
				) ) ) {
			final var message = "Bulk JSON assignment has incompatible document encodings for " + application.getName();
			if ( parameter ) {
				throw new QueryArgumentException( message, application.getJavaType(), value );
			}
			throw new SemanticException( message );
		}
	}

}
