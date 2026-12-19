package org.hibernate.sql.results.jdbc.internal;

import java.io.Serializable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.EnumType;

import org.hibernate.dialect.Dialect;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.spi.TypeConfiguration;

/// JDBC metadata needed to resolve a column type using the reading session factory.
/// A resolved [BasicType] may refer to a managed converter or other mapping state
/// which cannot be serialized with the query result.
public record JdbcColumnType(@Nonnull String name, int code, int length, int precision, int scale)
		implements Serializable {
	public <J> @Nonnull BasicType<J> resolve(
			@Nullable JavaType<J> explicitJavaType,
			@Nonnull TypeConfiguration typeConfiguration
	) {
		final var dialect = typeConfiguration.getCurrentBaseSqlTypeIndicators().getDialect();
		final var jdbcType = dialect.resolveSqlTypeDescriptor(
				name,
				code,
				length,
				scale,
				typeConfiguration.getJdbcTypeRegistry()
		);
		final var registry = typeConfiguration.getBasicTypeRegistry();
		if ( explicitJavaType == null ) {
			@SuppressWarnings("unchecked")
			final var javaType = (JavaType<J>) jdbcType.getRecommendedJavaType( length, scale, typeConfiguration );
			return registry.resolve( javaType, jdbcType );
		}
		else {
			// Prefer the JDBC type recommended by the explicit Java type.
			final var recommended = explicitJavaType.getRecommendedJdbcType( indicators( jdbcType, typeConfiguration ) );
			return registry.resolve( explicitJavaType, recommended );
		}
	}

	private @Nonnull JdbcTypeIndicators indicators(
			@Nonnull JdbcType jdbcType,
			@Nonnull TypeConfiguration typeConfiguration
	) {
		return new JdbcTypeIndicators() {
			@Override
			@Nonnull
			public TypeConfiguration getTypeConfiguration() {
				return typeConfiguration;
			}

			@Override
			public long getColumnLength() {
				return length;
			}

			@Override
			public int getColumnPrecision() {
				return precision;
			}

			@Override
			public int getColumnScale() {
				return scale;
			}

			@Override
			public EnumType getEnumeratedType() {
				return jdbcType.isNumber() ? EnumType.ORDINAL : EnumType.STRING;
			}

			@Override
			public Dialect getDialect() {
				return typeConfiguration.getCurrentBaseSqlTypeIndicators().getDialect();
			}
		};
	}
}
