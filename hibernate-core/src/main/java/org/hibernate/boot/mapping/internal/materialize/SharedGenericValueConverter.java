package org.hibernate.boot.mapping.internal.materialize;

import org.hibernate.TypeMismatchException;
import org.hibernate.mapping.BasicValue;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.internal.SharedGenericBasicType;

/// Retains an application's domain type while delegating its wire representation
/// to the inherited declaration's complete relational mapping.
///
/// @author Steve Ebersole
final class SharedGenericValueConverter<D, R> implements BasicValueConverter<D, R> {
	private final String role;
	private final JavaType<D> domainType;
	private final BasicValue.Resolution<?> storage;

	SharedGenericValueConverter(
			String role,
			JavaType<D> domainType,
			BasicValue.Resolution<?> storage
	) {
		this.role = role;
		this.domainType = domainType;
		this.storage = storage;
	}

	@Override
	@SuppressWarnings("unchecked")
	public D toDomainValue(R relational) {
		final var converter = (BasicValueConverter<Object, R>) storage.getJdbcMapping().getValueConverter();
		final Object domain;
		try {
			domain = converter == null ? relational : converter.toDomainValue( relational );
		}
		catch (ClassCastException cause) {
			final var failure = new TypeMismatchException( "Canonical converter for generic attribute '" + role
					+ "' could not decode a value compatible with " + domainType.getTypeName() );
			failure.initCause( cause );
			throw failure;
		}
		validate( domainType, domain );
		return (D) domain;
	}

	@Override
	@SuppressWarnings("unchecked")
	public R toRelationalValue(D domain) {
		validate( domainType, domain );
		validate( storage.getDomainJavaType(), domain );
		final var inputType = SharedGenericBasicType.storageInputType( storage.getJdbcMapping() );
		if ( domain != null && !inputType.isInstance( domain ) ) {
			throw new TypeMismatchException( "Generic attribute '" + role + "' uses a canonical codec expecting "
					+ inputType.getTypeName() + " but received " + domain.getClass().getTypeName() );
		}
		final var converter = (BasicValueConverter<Object, R>) storage.getJdbcMapping().getValueConverter();
		return converter == null ? (R) domain : converter.toRelationalValue( domain );
	}

	private void validate(JavaType<?> type, Object value) {
		if ( value != null && !type.isInstance( value ) ) {
			throw new TypeMismatchException( "Generic attribute '" + role + "' expects "
					+ type.getTypeName() + " but received " + value.getClass().getTypeName() );
		}
	}

	@Override
	public JavaType<D> getDomainJavaType() {
		return domainType;
	}

	@Override
	@SuppressWarnings("unchecked")
	public JavaType<R> getRelationalJavaType() {
		return (JavaType<R>) storage.getJdbcMapping().getJdbcJavaType();
	}
}
