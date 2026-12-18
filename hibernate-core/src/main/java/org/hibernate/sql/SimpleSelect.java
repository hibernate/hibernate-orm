package org.hibernate.sql;

import jakarta.annotation.Nonnull;
import org.hibernate.dialect.lock.spi.Operation;

import org.hibernate.dialect.lock.spi.TransactionConcurrency;

import org.hibernate.Internal;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.internal.LockingSqlRewriterSupport;
import org.hibernate.dialect.lock.spi.LockingClauseRequest;
import org.hibernate.dialect.lock.spi.PessimisticLockKind;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.internal.TableLockHintRendererSupport;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.ast.internal.ParameterMarkerStrategyStandard;
import org.hibernate.sql.spi.ParameterMarkerStrategy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A SQL {@code SELECT} statement with no table joins.
 *
 * @author Gavin King
 */
@Internal
public class SimpleSelect implements RestrictionRenderingContext {
	protected String tableName;
	protected String orderBy;
	protected String comment;

	protected List<String> columns = new ArrayList<>();
	protected Map<String, String> aliases = new HashMap<>();
	protected List<Restriction> restrictions = new ArrayList<>();

	protected LockOptions lockOptions = new LockOptions( LockMode.READ );
	private boolean currentRead;

	private final Dialect dialect;
	private final TransactionConcurrency concurrency;
	private final ParameterMarkerStrategy parameterMarkerStrategy;
	private int parameterCount;

	public SimpleSelect(final SessionFactoryImplementor factory) {
		final JdbcServices jdbcServices = factory.getJdbcServices();
		this.dialect = jdbcServices.getDialect();
		this.concurrency = jdbcServices.getJdbcEnvironment().getTransactionConcurrency();
		this.parameterMarkerStrategy = jdbcServices.getParameterMarkerStrategy();
	}

	public SimpleSelect(Dialect dialect) {
		this( dialect, ParameterMarkerStrategyStandard.INSTANCE );
	}

	public SimpleSelect(Dialect dialect, ParameterMarkerStrategy parameterMarkerStrategy) {
		this.dialect = dialect;
		this.concurrency = null;
		this.parameterMarkerStrategy = parameterMarkerStrategy;
	}

	@Override
	public String makeParameterMarker() {
		return parameterMarkerStrategy.createMarker( ++parameterCount, null );
	}

	/**
	 * Sets the name of the table we are selecting from
	 */
	public SimpleSelect setTableName(String tableName) {
		this.tableName = tableName;
		return this;
	}

	/**
	 * Adds selections
	 */
	public SimpleSelect addColumns(String[] columnNames) {
		for ( String columnName : columnNames ) {
			if ( columnName != null ) {
				addColumn( columnName );
			}
		}
		return this;
	}

	/**
	 * Adds a selection
	 */
	public SimpleSelect addColumn(String columnName) {
		columns.add( columnName );
		return this;
	}

	/**
	 * Adds a selection, with an alias
	 */
	public SimpleSelect addColumn(String columnName, String alias) {
		columns.add( columnName );
		aliases.put( columnName, alias );
		return this;
	}

	/**
	 * Appends a complete {@linkplain org.hibernate.annotations.SQLRestriction where} condition.
	 * The {@code condition} is added as-is.
	 */
	public SimpleSelect addWhereToken(String condition) {
		if ( condition != null ) {
			restrictions.add( new CompleteRestriction( condition ) );
		}
		return this;
	}

	/**
	 * Appends a restriction comparing the {@code columnName} for equality with a parameter
	 *
	 * @see #addRestriction(String, ComparisonRestriction.Operator, String)
	 */
	public SimpleSelect addRestriction(String columnName) {
		return addRestriction( new ComparisonRestriction( columnName ) );
	}

	public SimpleSelect addRestriction(@Nonnull Restriction restriction) {
		restrictions.add( restriction );
		return this;
	}

	/**
	 * Appends a restriction based on the comparison between {@code lhs} and {@code rhs}.
	 * <p>
	 * The {@code rhs} is checked for parameter marker and processed via {@link ParameterMarkerStrategy}
	 * if needed.
	 */
	public SimpleSelect addRestriction(String lhs, ComparisonRestriction.Operator op, String rhs) {
		restrictions.add( new ComparisonRestriction( lhs, op, rhs ) );
		return this;
	}

	/**
	 * Appends a restriction comparing each name in {@code columnNames} for equality with a parameter
	 *
	 * @see #addRestriction(String)
	 */
	public SimpleSelect addRestriction(String... columnNames) {
		for ( int i = 0; i < columnNames.length; i++ ) {
			if ( columnNames[i] != null ) {
				addRestriction( columnNames[i] );
			}
		}
		return this;
	}

	/**
	 * Appends a restriction requiring the {@code columnName} to be null
	 */
	public @Nonnull SimpleSelect addColumnIsNullRestriction(@Nonnull String columnName) {
		restrictions.add( new NullnessRestriction( columnName ) );
		return this;
	}

	public SimpleSelect setLockOptions(LockOptions lockOptions) {
		LockOptions.copy( lockOptions, this.lockOptions );
		return this;
	}

	public SimpleSelect setLockMode(LockMode lockMode) {
		this.lockOptions.setLockMode( lockMode );
		return this;
	}

	/**
	 * Specify that this select is a "current read", which must return the
	 * latest committed state of the selected rows, waiting for the outcome
	 * of any concurrent uncommitted write to them, instead of returning
	 * state from a snapshot. On a database where a plain read already
	 * behaves this way, nothing extra is rendered.
	 *
	 * @see LockingSupport#renderCurrentReadTableHint(String, TransactionConcurrency)
	 * @see LockingSupport#renderCurrentReadClause(TransactionConcurrency)
	 */
	public SimpleSelect setCurrentRead(boolean currentRead) {
		this.currentRead = currentRead;
		return this;
	}

	public SimpleSelect setOrderBy(String orderBy) {
		this.orderBy = orderBy;
		return this;
	}

	public SimpleSelect setComment(String comment) {
		this.comment = comment;
		return this;
	}

	public String toStatementString() {
		final StringBuilder buf = new StringBuilder(
				columns.size() * 10 +
						tableName.length() +
						restrictions.size() * 10 +
						10
		);

		applyComment( buf );
		applySelectClause( buf );
		applyFromClause( buf );
		applyWhereClause( buf );
		applyOrderBy( buf );

		// Table hints are already rendered by applyFromClause(). Some profiles
		// additionally need a statement-level clause to retain those locks.
		if ( lockOptions != null
				&& dialect.getLockingSupport().getMetadata().getPessimisticLockStyle() == PessimisticLockStyle.TABLE_HINT
				&& LockingSqlRewriterSupport.interpretLockKind( lockOptions ) != PessimisticLockKind.NONE ) {
			buf.append( dialect.getLockingSupport().getLockingClauseRenderer().render( new LockingClauseRequest(
					LockingSqlRewriterSupport.interpretLockKind( lockOptions ),
					LockingSqlRewriterSupport.effectiveTimeout( lockOptions ), List.of() ) ) );
		}

		final String selectString = (lockOptions != null)
				? LockingSqlRewriterSupport.rewrite(
						dialect.getLockingSupport(),
						buf.toString(),
						lockOptions,
						null
				).sql()
				: buf.toString();

		return needsExplicitCurrentRead()
				? selectString + dialect.getLockingSupport().renderCurrentReadClause( concurrency )
				: selectString;
	}

	private boolean needsExplicitCurrentRead() {
		if ( currentRead && concurrency == null ) {
			throw new IllegalStateException( "Current reads require a SimpleSelect constructed with a SessionFactory" );
		}
		return currentRead && (!concurrency.getReadGuarantees( Operation.READ ).isCurrentRead()
				&& concurrency.supports( Operation.CURRENT_READ )
				&& concurrency.getReadGuarantees( Operation.CURRENT_READ ).isCurrentRead());
	}

	private void applyComment(StringBuilder buf) {
		if ( comment != null ) {
			buf.append( "/* " ).append( org.hibernate.sql.spi.SqlComments.escape( comment ) ).append( " */ " );
		}
	}

	private void applySelectClause(StringBuilder buf) {
		buf.append( "select " );

		boolean appendComma = false;
		final Set<String> uniqueColumns = new HashSet<>();
		for ( int i = 0; i < columns.size(); i++ ) {
			final String col = columns.get( i );
			final String alias = aliases.get( col );

			if ( uniqueColumns.add( alias == null ? col : alias ) ) {
				if ( appendComma ) {
					buf.append( ", " );
				}
				buf.append( col );
				if ( alias != null && !alias.equals( col ) ) {
					buf.append( " as " ).append( alias );
				}
				appendComma = true;
			}
		}
	}

	private void applyFromClause(StringBuilder buf) {
		buf.append( " from " ).append( TableLockHintRendererSupport.renderTableReference(
				dialect.getLockingSupport(),
				lockOptions,
				tableName
		) );
		if ( needsExplicitCurrentRead() ) {
			buf.append( dialect.getLockingSupport().renderCurrentReadTableHint( tableName, concurrency ) );
		}
		if ( tableName.charAt( 0 ) == '(' ) {
			buf.append( " r" );
		}
	}

	private void applyWhereClause(StringBuilder buf) {
		if ( restrictions.isEmpty() ) {
			return;
		}

		buf.append( " where " );

		for ( int i = 0; i < restrictions.size(); i++ ) {
			if ( i > 0 ) {
				buf.append( " and " );
			}

			final Restriction restriction = restrictions.get( i );
			restriction.render( buf, this );
		}
	}

	private void applyOrderBy(StringBuilder buf) {
		if ( orderBy != null ) {
			buf.append( ' ' ).append( orderBy );
		}
	}

}
