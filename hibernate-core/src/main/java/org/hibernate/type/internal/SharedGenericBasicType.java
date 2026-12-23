package org.hibernate.type.internal;

import jakarta.persistence.AttributeConverter;

import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
import org.hibernate.type.BasicType;
import org.hibernate.type.CustomType;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.descriptor.java.SerializableJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;

import static org.hibernate.internal.util.GenericsHelper.erasedType;
import static org.hibernate.internal.util.GenericsHelper.typeArguments;
import static org.hibernate.sql.Template.TEMPLATE;

/// An application-specific domain type using the inherited declaration's JDBC
/// endpoints. In particular, custom type endpoints must not be reconstructed
/// from just their JDBC descriptor.
///
/// @author Steve Ebersole
@Internal
public final class SharedGenericBasicType<D> extends ConvertedBasicTypeImpl<D> {
	private final JdbcMapping storage;
	private final MutabilityPlan<D> mutability;

	public SharedGenericBasicType(
			String name,
			JdbcMapping storage,
			BasicValueConverter<D, ?> converter,
			MutabilityPlan<D> mutability
	) {
		super( name, storage, converter );
		this.storage = storage;
		this.mutability = mutability == null ? converter.getDomainJavaType().getMutabilityPlan() : mutability;
	}

	@Override
	protected MutabilityPlan<D> getMutabilityPlan() {
		return mutability;
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> Object convertToRelationalValue(T value) {
		// The converter validates dynamic inputs before JdbcMapping's assertion
		// can turn an invalid raw entity value into an AssertionError.
		return getValueConverter().toRelationalValue( value );
	}

	public JdbcMapping getStorageMapping() {
		return storage;
	}

	public boolean requiresSqlDecoding() {
		if ( getValueConverter() instanceof SharedGenericJsonConverter<?> ) {
			return getJavaTypeDescriptor().getJavaTypeClass() != String.class;
		}
		final var physical = physicalStorage();
		return physical instanceof CustomType<?>
				|| physical.getValueConverter() != null
				|| physical.getJdbcJavaType() instanceof SerializableJavaType<?> && physical.getJdbcType().isBinary()
				|| !getJavaTypeDescriptor().getJavaTypeClass().isAssignableFrom(
						physical.getJdbcJavaType().getJavaTypeClass()
				);
	}

	public boolean acceptsDomainValue(Object value) {
		return getValueConverter() instanceof SharedGenericJsonConverter<?> json ? json.accepts( value )
				: value == null || getJavaTypeDescriptor().isInstance( value )
				&& physicalStorage().getJavaTypeDescriptor().isInstance( value )
				&& storageInputType( storage ).isInstance( value );
	}

	public boolean acceptsDomainJavaType(Class<?> javaType) {
		return getValueConverter() instanceof SharedGenericJsonConverter<?> json ? json.acceptsType( javaType )
				: getJavaTypeDescriptor().getJavaTypeClass().isAssignableFrom( javaType )
				&& physicalStorage().getJavaTypeDescriptor().getJavaTypeClass().isAssignableFrom( javaType )
				&& storageInputType( storage ).isAssignableFrom( javaType );
	}

	public Class<?> expectedJavaType(Object value) {
		if ( getValueConverter() instanceof SharedGenericJsonConverter<?> || !getJavaTypeDescriptor().isInstance( value ) ) {
			return getJavaType();
		}
		final var physical = physicalStorage();
		return physical.getJavaTypeDescriptor().isInstance( value ) ? storageInputType( storage )
				: physical.getJavaTypeDescriptor().getJavaTypeClass();
	}

	public static Class<?> storageInputType(JdbcMapping mapping) {
		while ( mapping instanceof SharedGenericBasicType<?> generic ) {
			mapping = generic.getStorageMapping();
		}
		final var converter = mapping.getValueConverter();
		if ( converter instanceof JpaAttributeConverter<?, ?> jpa ) {
			return erasedType( typeArguments( AttributeConverter.class, jpa.getConverterJavaType().getJavaTypeClass() )[0] );
		}
		return converter == null ? mapping.getJavaTypeDescriptor().getJavaTypeClass()
				: converter.getDomainJavaType().getJavaTypeClass();
	}

	public static boolean hasSqlReadTransformation(JdbcMappingContainer mapping) {
		if ( mapping instanceof SelectableMapping selectable ) {
			final var transformer = selectable.getValueTransformer();
			if ( transformer instanceof SqlColumnTransformer sql ) {
				final var read = sql.readTemplate();
				return selectable.isFormula() || read != null
						&& !read.equals( TEMPLATE + '.' + selectable.getSelectionExpression() )
						&& !read.equals( selectable.getSelectionExpression() );
			}
			return selectable.isFormula() || transformer instanceof SqlColumnValueTransformer;
		}
		return false;
	}

	private JdbcMapping physicalStorage() {
		var physical = storage;
		while ( physical instanceof SharedGenericBasicType<?> generic ) {
			physical = generic.getStorageMapping();
		}
		return physical;
	}

	@Override
	@SuppressWarnings("unchecked")
	public <X> BasicType<X> resolveIndicatedType(JdbcTypeIndicators indicators, JavaType<X> domainType) {
		// The declaration has already applied its JDBC indicators. Recommending
		// storage again from an application JavaType would discard the codec.
		return (BasicType<X>) this;
	}

	@Override
	@SuppressWarnings("unchecked")
	public ValueBinder<D> getJdbcValueBinder() {
		return storage.getJdbcValueBinder();
	}

	@Override
	@SuppressWarnings("unchecked")
	public ValueExtractor<D> getJdbcValueExtractor() {
		return (ValueExtractor<D>) storage.getJdbcValueExtractor();
	}

	@Override
	public JdbcLiteralFormatter getJdbcLiteralFormatter() {
		return storage.getJdbcLiteralFormatter();
	}
}
