package org.hibernate.mapping;

import org.hibernate.Incubating;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.ColumnValueTransformerFactory;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.MappingContext;
import org.hibernate.type.spi.TypeConfiguration;

import jakarta.annotation.Nullable;

/**
 * Models the commonality between a {@link Column} and a {@link Formula} (computed value).
 */
public sealed interface Selectable permits Column, Formula {
	/**
	 * The selectable's "canonical" text representation
	 */
	String getText();

	/**
	 * The selectable's text representation accounting for the Dialect's
	 * quoting, if quoted
	 */
	String getText(Dialect dialect);

	/**
	 * Does this selectable represent a formula?  {@code true} indicates
	 * it is a formula; {@code false} indicates it is a physical column
	 */
	boolean isFormula();

	/**
	 * Any custom read expression for this selectable.  Only pertinent
	 * for physical columns (not formulas)
	 *
	 * @see org.hibernate.annotations.ColumnTransformer
	 */
	String getCustomReadExpression();

	/**
	 * Any custom write expression for this selectable.  Only pertinent
	 * for physical columns (not formulas)
	 *
	 * @see org.hibernate.annotations.ColumnTransformer
	 */
	String getCustomWriteExpression();

	/**
	 * The factory for the transformation applied when this selectable is read or written.
	 * Only pertinent for physical columns (not formulas)
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	default @Nullable ColumnValueTransformerFactory getValueTransformerFactory() {
		return null;
	}

	/**
	 * The transformation to use for this selectable in the runtime mapping.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	default @Nullable ColumnValueTransformer getValueTransformer(SessionFactoryImplementor factory) {
		final var transformerFactory = getValueTransformerFactory();
		return transformerFactory == null ? null : transformerFactory.forSessionFactory( factory );
	}

	/**
	 * @deprecated new read-by-position paradigm means that these generated
	 * aliases are no longer needed
	 */
	@Deprecated(since = "6.0")
	String getAlias(Dialect dialect);

	/**
	 * @deprecated new read-by-position paradigm means that these generated
	 * aliases are no longer needed
	 */
	@Deprecated(since = "6.0")
	String getAlias(Dialect dialect, Table table);

	String getTemplate(Dialect dialect, TypeConfiguration typeConfiguration);

	@Incubating(since = "6.2")
	default String getWriteExpr() {
		final String customWriteExpression = getCustomWriteExpression();
		return customWriteExpression == null || customWriteExpression.isEmpty()
				? "?"
				: customWriteExpression;
	}

	@Incubating(since = "6.2")
	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	default String getWriteExpr(JdbcMapping jdbcMapping, Dialect dialect, MappingContext mappingContext) {
		final Size size = this instanceof Column column ? column.getColumnSize( dialect, mappingContext ) : null;
		return jdbcMapping.getJdbcType().wrapWriteExpression( getWriteExpr(), size, dialect );
	}
}
