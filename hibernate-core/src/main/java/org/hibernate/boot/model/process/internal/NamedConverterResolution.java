package org.hibernate.boot.model.process.internal;

import java.lang.reflect.Type;
import java.lang.reflect.InvocationTargetException;
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;

import jakarta.persistence.AttributeConverter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Mutability;
import org.hibernate.boot.model.convert.internal.ConverterDescriptors;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.convert.spi.JpaAttributeConverterCreationContext;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.models.ModelsException;
import org.hibernate.mapping.BasicValue;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.converter.internal.AttributeConverterMutabilityPlan;
import org.hibernate.type.descriptor.converter.internal.TimeZoneAdjustmentConverter;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.descriptor.java.BasicJavaType;
import org.hibernate.type.descriptor.java.ImmutableMutabilityPlan;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.internal.CustomMutabilityConvertedBasicTypeImpl;
import org.hibernate.type.internal.CustomMutabilityConvertedPrimitiveBasicTypeImpl;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * @author Steve Ebersole
 */
public class NamedConverterResolution<J> implements BasicValue.Resolution<J> {

	public static <T> NamedConverterResolution<T> from(
			ConverterDescriptor<T,?> converterDescriptor,
			Function<TypeConfiguration, BasicJavaType<?>> explicitJtdAccess,
			Function<TypeConfiguration, JdbcType> explicitStdAccess,
			Function<TypeConfiguration, MutabilityPlan<?>> explicitMutabilityPlanAccess,
			Type resolvedJavaType,
			JdbcTypeIndicators sqlTypeIndicators,
			JpaAttributeConverterCreationContext converterCreationContext,
			MetadataBuildingContext context) {
		final var typeConfiguration = context.getTypeConfiguration();
		return fromInternal(
				explicitJtdAccess == null ? null : explicitJtdAccess.apply( typeConfiguration ),
				explicitStdAccess == null ? null : explicitStdAccess.apply( typeConfiguration ),
				explicitMutabilityPlanAccess == null ? null : explicitMutabilityPlanAccess.apply( typeConfiguration ),
				converter( converterCreationContext, converterDescriptor ),
				resolvedJavaType,
				sqlTypeIndicators,
				context
		);
	}

	public static <T> NamedConverterResolution<T> from(
			ConverterDescriptor<T,?> converterDescriptor,
			BasicJavaType<?> explicitJtd,
			JdbcType explicitStd,
			MutabilityPlan<?> explicitMutabilityPlan,
			Type resolvedJavaType,
			JdbcTypeIndicators sqlTypeIndicators,
			JpaAttributeConverterCreationContext converterCreationContext,
			MetadataBuildingContext context) {
		return fromInternal(
				explicitJtd,
				explicitStd,
				explicitMutabilityPlan,
				converter( converterCreationContext, converterDescriptor ),
				resolvedJavaType,
				sqlTypeIndicators,
				context
		);
	}

	public static <T> NamedConverterResolution<T> from(
			String name,
			Function<TypeConfiguration, BasicJavaType<?>> explicitJtdAccess,
			Function<TypeConfiguration, JdbcType> explicitStdAccess,
			Function<TypeConfiguration, MutabilityPlan<?>> explicitMutabilityPlanAccess,
			JdbcTypeIndicators sqlTypeIndicators,
			JpaAttributeConverterCreationContext converterCreationContext,
			MetadataBuildingContext context) {
		assert name.startsWith( ConverterDescriptor.TYPE_NAME_PREFIX );
		final String converterClassName = name.substring( ConverterDescriptor.TYPE_NAME_PREFIX.length() );
		final Class<? extends AttributeConverter<T, ?>> converterClass =
				context.getClassLoaderService().classForName( converterClassName );
		final var converterDescriptor = ConverterDescriptors.of( converterClass );
		final var typeConfiguration = context.getTypeConfiguration();
		return fromInternal(
				explicitJtdAccess == null ? null : explicitJtdAccess.apply( typeConfiguration ),
				explicitStdAccess == null ? null : explicitStdAccess.apply( typeConfiguration ),
				explicitMutabilityPlanAccess == null ? null : explicitMutabilityPlanAccess.apply( typeConfiguration ),
				converter( converterCreationContext, converterDescriptor ),
				null,
				sqlTypeIndicators,
				context
		);
	}

	public static <T> NamedConverterResolution<T> from(
			String name,
			BasicJavaType<?> explicitJtd,
			JdbcType explicitStd,
			MutabilityPlan<?> explicitMutabilityPlan,
			JdbcTypeIndicators sqlTypeIndicators,
			JpaAttributeConverterCreationContext converterCreationContext,
			MetadataBuildingContext context) {
		assert name.startsWith( ConverterDescriptor.TYPE_NAME_PREFIX );
		final String converterClassName = name.substring( ConverterDescriptor.TYPE_NAME_PREFIX.length() );
		final Class<? extends AttributeConverter<T, ?>> converterClass =
				context.getClassLoaderService().classForName( converterClassName );
		final var converterDescriptor = ConverterDescriptors.of( converterClass );
		return fromInternal(
				explicitJtd,
				explicitStd,
				explicitMutabilityPlan,
				converter( converterCreationContext, converterDescriptor ),
				null,
				sqlTypeIndicators,
				context
		);
	}

	private static <T, S> JpaAttributeConverter<T, S> converter(
			JpaAttributeConverterCreationContext converterCreationContext,
			ConverterDescriptor<T,S> converterDescriptor) {
		return converterDescriptor.createJpaAttributeConverter(converterCreationContext);
	}

	private static <T,S> NamedConverterResolution<T> fromInternal(
			BasicJavaType<?> explicitJtd,
			JdbcType explicitJdbcType,
			MutabilityPlan<?> explicitMutabilityPlan,
			JpaAttributeConverter<T,S> converter,
			Type resolvedJavaType,
			JdbcTypeIndicators sqlTypeIndicators,
			MetadataBuildingContext context) {
		//noinspection unchecked
		final var explicitJavaType = (JavaType<T>) explicitJtd;

		final var domainJtd =
				explicitJavaType != null
						? explicitJavaType
						: converter.getDomainJavaType();

		final var relationalJtd = converter.getRelationalJavaType();

		final var jdbcType = explicitJdbcType != null
				? explicitJdbcType
				: relationalJtd.getRecommendedJdbcType( sqlTypeIndicators );

		final var mutabilityPlan = determineMutabilityPlan(
				explicitMutabilityPlan,
				converter,
				domainJtd
		);

		//noinspection unchecked
		final var primitiveClass = resolvedJavaType instanceof Class<?> clazz && clazz.isPrimitive()
				? (Class<T>) resolvedJavaType
				: null;

		return new NamedConverterResolution<>(
				domainJtd,
				relationalJtd,
				jdbcType,
				converter,
				mutabilityPlan,
				primitiveClass
		);
	}

	private static <T> MutabilityPlan<T> determineMutabilityPlan(
			MutabilityPlan<?> explicitMutabilityPlan,
			JpaAttributeConverter<T, ?> converter,
			JavaType<T> domainJtd) {
		//noinspection unchecked
		if ( TimeZoneAdjustmentConverter.class.isAssignableFrom( converter.getConverterJavaType().getJavaTypeClass() ) ) {
			@SuppressWarnings("unchecked")
			final var adjustment = (TimeZoneAdjustmentConverter<T>) converter.getConverterBean().getBeanInstance();
			return explicitMutabilityPlan == null ? adjustment.getMutabilityPlan()
					: adjustment.getMutabilityPlan( (MutabilityPlan<T>) explicitMutabilityPlan );
		}
		else if ( explicitMutabilityPlan != null ) {
			return (MutabilityPlan<T>) explicitMutabilityPlan;
		}
		else if ( converter.getConverterJavaType().getJavaTypeClass().isAnnotationPresent( Mutability.class ) ) {
			return instantiateMutabilityPlan( converter.getConverterJavaType().getJavaTypeClass().getAnnotation( Mutability.class ) );
		}
		else if ( converter.getConverterJavaType().getJavaTypeClass().isAnnotationPresent( Immutable.class ) ) {
			return ImmutableMutabilityPlan.instance();
		}
		else if ( !domainJtd.getMutabilityPlan().isMutable()
				&& !isCollection( domainJtd.getJavaTypeClass() ) ) {
			// if the domain JavaType is immutable, use the immutability plan
			// NOTE: ignore this for collection-as-basic mappings.
			return ImmutableMutabilityPlan.instance();
		}
		else {
			return new AttributeConverterMutabilityPlan<>( converter, true );
		}
	}

	private static <T> MutabilityPlan<T> instantiateMutabilityPlan(Mutability mutability) {
		try {
			//noinspection unchecked
			return (MutabilityPlan<T>) mutability.value().getConstructor().newInstance();
		}
		catch (InstantiationException | IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
			final ModelsException modelsException = new ModelsException(
					"Error instantiating converter @Mutability plan - " + mutability.value().getName()
			);
			modelsException.addSuppressed( e );
			throw modelsException;
		}
	}

	private static boolean isCollection(Class<?> javaType) {
		return Collection.class.isAssignableFrom( javaType )
			|| Map.class.isAssignableFrom( javaType );
	}


	private final JavaType<J> domainJtd;
	private final JavaType<?> relationalJtd;
	private final JdbcType jdbcType;

	private final JpaAttributeConverter<J,?> valueConverter;
	private final MutabilityPlan<J> mutabilityPlan;

	private final JdbcMapping jdbcMapping;

	private final BasicType<J> legacyResolvedType;

	private NamedConverterResolution(
			JavaType<J> domainJtd,
			JavaType<?> relationalJtd,
			JdbcType jdbcType,
			JpaAttributeConverter<J,?> valueConverter,
			MutabilityPlan<J> mutabilityPlan,
			Class<J> primitiveClass) {
		assert domainJtd != null;
		this.domainJtd = domainJtd;

		assert relationalJtd != null;
		this.relationalJtd = relationalJtd;

		assert jdbcType != null;
		this.jdbcType = jdbcType;

		assert valueConverter != null;
		this.valueConverter = valueConverter;

		assert mutabilityPlan != null;
		this.mutabilityPlan = mutabilityPlan;

		this.legacyResolvedType = legacyResolvedType(
				ConverterDescriptor.TYPE_NAME_PREFIX
						+ valueConverter.getConverterJavaType().getTypeName(),
				String.format(
						"BasicType adapter for AttributeConverter<%s,%s>",
						domainJtd.getTypeName(),
						relationalJtd.getTypeName()
				),
				jdbcType,
				valueConverter,
				primitiveClass,
				mutabilityPlan
		);
		this.jdbcMapping = legacyResolvedType;
	}

	private static <J> BasicType<J> legacyResolvedType(
			String name,
			String description,
			JdbcType jdbcType,
			BasicValueConverter<J, ?> converter,
			Class<J> primitiveClass,
			MutabilityPlan<J> mutabilityPlan) {
		if ( primitiveClass != null ) {
			assert primitiveClass.isPrimitive();
			return new CustomMutabilityConvertedPrimitiveBasicTypeImpl<>(
					name,
					description,
					jdbcType,
					converter,
					primitiveClass,
					mutabilityPlan
			);
		}
		else {
			return new CustomMutabilityConvertedBasicTypeImpl<>(
					name,
					description,
					jdbcType,
					converter,
					mutabilityPlan
			);
		}
	}

	@Override
	public BasicType<J> getLegacyResolvedBasicType() {
		return legacyResolvedType;
	}

	@Override
	public JavaType<J> getDomainJavaType() {
		return domainJtd;
	}

	@Override
	public JavaType<?> getRelationalJavaType() {
		return relationalJtd;
	}

	@Override
	public JdbcType getJdbcType() {
		return jdbcType;
	}

	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	@Override
	public JpaAttributeConverter<J,?> getValueConverter() {
		return valueConverter;
	}

	@Override
	public MutabilityPlan<J> getMutabilityPlan() {
		return mutabilityPlan;
	}

	@Override
	public String toString() {
		return "NamedConverterResolution(" + valueConverter.getConverterBean().getBeanClass().getName() + ')';
	}

}
