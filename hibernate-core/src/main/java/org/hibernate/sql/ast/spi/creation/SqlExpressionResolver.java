package org.hibernate.sql.ast.spi.creation;

import java.util.function.Function;

import jakarta.annotation.Nullable;
import org.hibernate.metamodel.mapping.EntityDiscriminatorMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.NestedColumnReference;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.type.NullType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

import static java.util.Locale.ROOT;

/**
 * Resolution of a SqlSelection reference for a given SqlSelectable.  Some
 * SqlSelectable are required to be qualified (e.g. a Column) - this is indicated
 * by the QualifiableSqlSelectable subtype.  The NonQualifiableSqlSelectable
 * subtype indicates a SqlSelectable that does not require qualification (e.g. a
 * literal).
 * <p>
 * The point of this contract is to allow "unique-ing" of SqlSelectable references
 * in a query to a single SqlSelection reference - effectively a caching of
 * SqlSelection instances keyed by the SqlSelectable (+ qualifier when applicable)
 * that it refers to.
 * <p>
 * Note also that the returns can be a specialized Expression represented by
 * {@link org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression}
 *
 * @author Steve Ebersole
 */
public interface SqlExpressionResolver {
	/**
	 * Helper for generating an expression key for a column reference.
	 *
	 * @see #resolveSqlExpression
	 */
	static ColumnReferenceKey createColumnReferenceKey(String tableExpression, String columnExpression, JdbcMapping jdbcMapping) {
		return createColumnReferenceKey( tableExpression, new SelectablePath( columnExpression ), jdbcMapping );
	}
	/**
	 * Helper for generating an expression key for a column reference.
	 *
	 * @see #resolveSqlExpression
	 */
	static ColumnReferenceKey createColumnReferenceKey(TableReference tableReference, String columnExpression, JdbcMapping jdbcMapping) {
		return createColumnReferenceKey( tableReference, new SelectablePath( columnExpression ), jdbcMapping );
	}
	static ColumnReferenceKey createColumnReferenceKey(TableReference tableReference, SelectablePath selectablePath, JdbcMapping jdbcMapping) {
		assert tableReference != null : "tableReference expected to be non-null";
		assert selectablePath != null : "selectablePath expected to be non-null";
		assert tableReference.getIdentificationVariable() != null : "tableReference#identificationVariable expected to be non-null";
		final String qualifier = tableReference.getIdentificationVariable();
		return createColumnReferenceKey( qualifier, selectablePath, jdbcMapping );
	}

	static ColumnReferenceKey createColumnReferenceKey(String qualifier, SelectablePath selectablePath, JdbcMapping jdbcMapping) {
		assert qualifier != null : "qualifier expected to be non-null";
		assert selectablePath != null : "selectablePath expected to be non-null";
		assert jdbcMapping != null : "jdbcMapping expected to be non-null";
		return new ColumnReferenceKey( qualifier, selectablePath, jdbcMapping );
	}

	static ColumnReferenceKey createColumnReferenceKey(String columnExpression) {
		assert columnExpression != null : "columnExpression expected to be non-null";
		return createColumnReferenceKey( "", new SelectablePath( columnExpression ), NullType.INSTANCE );
	}

	/**
	 * Convenience form for creating a key from table expression and SelectableMapping
	 */
	static ColumnReferenceKey createColumnReferenceKey(String tableExpression, SelectableMapping selectable) {
		return createColumnReferenceKey( tableExpression, keyPath( selectable ), selectable.getJdbcMapping() );
	}

	/**
	 * Convenience form for creating a key from TableReference and SelectableMapping
	 */
	static ColumnReferenceKey createColumnReferenceKey(TableReference tableReference, SelectableMapping selectable) {
		assert tableReference.containsAffectedTableName( selectable.getContainingTableExpression() )
				: String.format( ROOT, "Expecting tables to match between TableReference (%s) and SelectableMapping (%s)", tableReference.getTableId(), selectable.getContainingTableExpression() );
		return createColumnReferenceKey( tableReference, keyPath( selectable ), selectable.getJdbcMapping() );
	}

	/**
	 * The path identifying a selectable in an expression key. The path of a formula
	 * is the name of its attribute, which may also be the name of a column of the
	 * same table, so a formula is identified by its expression instead.
	 */
	private static SelectablePath keyPath(SelectableMapping selectable) {
		return selectable.isFormula()
				? new SelectablePath( selectable.getSelectionExpression() )
				: selectable.getSelectablePath();
	}

	/**
	 * Convenience form for creating a key from TableReference and EntityDiscriminatorMapping
	 *
	 * @deprecated Use {@link #createColumnReferenceKey(TableReference, SelectableMapping)} instead
	 */
	@Deprecated(forRemoval = true)
	static ColumnReferenceKey createDiscriminatorColumnReferenceKey(TableReference tableReference, EntityDiscriminatorMapping discriminatorMapping) {
		assert tableReference.containsAffectedTableName( discriminatorMapping.getContainingTableExpression() )
				: String.format( ROOT, "Expecting tables to match between TableReference (%s) and SelectableMapping (%s)", tableReference.getTableId(), discriminatorMapping.getContainingTableExpression() );
		return createColumnReferenceKey( tableReference, discriminatorMapping.getSelectablePath(), discriminatorMapping.getJdbcMapping() );
	}

	default Expression resolveSqlExpression(TableReference tableReference, SelectableMapping selectableMapping) {
		return resolveSqlExpression(
				createColumnReferenceKey( tableReference, selectableMapping ),
				processingState -> tableReference.isEmbeddableFunctionTableReference()
						? new NestedColumnReference(
								tableReference.asEmbeddableFunctionTableReference(),
								selectableMapping
						)
						: new ColumnReference( tableReference, selectableMapping )
		);
	}


	/**
	 * Given a qualifier + a qualifiable {@link org.hibernate.metamodel.mapping.SqlExpressible},
	 * resolve the (Sql)Expression reference.
	 */
	Expression resolveSqlExpression(ColumnReferenceKey key, Function<SqlAstProcessingState,Expression> creator);

	/**
	 * Resolve the SqlSelection for the given expression
	 */
	SqlSelection resolveSqlSelection(
			Expression expression,
			JavaType<?> javaType,
			@Nullable FetchParent fetchParent,
			TypeConfiguration typeConfiguration);

	final class ColumnReferenceKey {
		private final String tableQualifier;
		private final SelectablePath selectablePath;
		private final JdbcMapping jdbcMapping;

		public ColumnReferenceKey(String tableQualifier, SelectablePath selectablePath, JdbcMapping jdbcMapping) {
			this.tableQualifier = tableQualifier;
			this.selectablePath = selectablePath;
			this.jdbcMapping = jdbcMapping;
		}

		@Override
		public boolean equals(Object o) {
			if ( this == o ) {
				return true;
			}
			if ( o == null || getClass() != o.getClass() ) {
				return false;
			}

			final ColumnReferenceKey that = (ColumnReferenceKey) o;
			return tableQualifier.equals( that.tableQualifier )
					&& selectablePath.equals( that.selectablePath )
					&& jdbcMapping.equals( that.jdbcMapping );
		}

		@Override
		public int hashCode() {
			int result = tableQualifier.hashCode();
			result = 31 * result + selectablePath.hashCode();
			result = 31 * result + jdbcMapping.hashCode();
			return result;
		}
	}
}
