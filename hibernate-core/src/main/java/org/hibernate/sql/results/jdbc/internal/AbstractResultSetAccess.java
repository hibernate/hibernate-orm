package org.hibernate.sql.results.jdbc.internal;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * Base implementation of {@link ResultSetAccess}.
 *
 * @author Steve Ebersole
 */
public abstract class AbstractResultSetAccess implements ResultSetAccess {
	private final SharedSessionContractImplementor persistenceContext;
	private ResultSetMetaData resultSetMetaData;

	public AbstractResultSetAccess(SharedSessionContractImplementor persistenceContext) {
		this.persistenceContext = persistenceContext;
	}

	protected abstract SessionFactoryImplementor getFactory();

	protected SharedSessionContractImplementor getPersistenceContext() {
		return persistenceContext;
	}

	private SqlExceptionHelper getSqlExceptionHelper() {
		return getFactory().getJdbcServices().getSqlExceptionHelper();
	}

	private Dialect getDialect() {
		return getFactory().getJdbcServices().getDialect();
	}

	private ResultSetMetaData getResultSetMetaData() {
		if ( resultSetMetaData == null ) {
			try {
				resultSetMetaData = getResultSet().getMetaData();
			}
			catch (SQLException e) {
				throw getSqlExceptionHelper()
						.convert( e, "Unable to access ResultSetMetaData" );
			}
		}

		return resultSetMetaData;
	}

	@Override
	public int getColumnCount() {
		try {
			return getResultSetMetaData().getColumnCount();
		}
		catch (SQLException e) {
			throw getSqlExceptionHelper()
					.convert( e, "Unable to access ResultSet column count" );
		}
	}

	@Override
	public int resolveColumnPosition(String columnName) {
		try {
			return getResultSet().findColumn( normalizeColumnName( columnName ) );
		}
		catch (SQLException e) {
			throw getSqlExceptionHelper()
					.convert( e, "Unable to find column position by name: " + columnName );
		}
	}

	private String normalizeColumnName(String columnName) {
		return getFactory().getJdbcServices().getJdbcEnvironment().getIdentifierHelper()
				.toMetaDataObjectName( Identifier.toIdentifier( columnName ) );
	}

	@Override
	public String resolveColumnName(int position) {
		try {
			return getDialect().getColumnAliasExtractor()
					.extractColumnAlias( getResultSetMetaData(), position );
		}
		catch (SQLException e) {
			throw getSqlExceptionHelper()
					.convert( e, "Unable to find column name by position" );
		}
	}

	@Override
	public int getResultCountEstimate() {
		return -1;
	}

	@Override
	public <J> @Nonnull BasicType<J> resolveType(
			int position,
			@Nullable JavaType<J> explicitJavaType,
			@Nonnull TypeConfiguration typeConfiguration
	) {
		try {
			return readColumnType( position ).resolve( explicitJavaType, typeConfiguration );
		}
		catch (SQLException e) {
			throw getSqlExceptionHelper()
					.convert( e, "Unable to determine JDBC type code for ResultSet position " + position );
		}
	}

	@Override
	public @Nullable JdbcColumnType getColumnTypeForCache(int position) {
		try {
			return readColumnType( position );
		}
		catch (SQLException e) {
			// A mapped attribute doesn't require type discovery. If the driver can't
			// describe the column, a later query requiring its type will miss the cache.
			return null;
		}
	}

	private @Nonnull JdbcColumnType readColumnType(int position) throws SQLException {
		final var metadata = getResultSetMetaData();
		final String name = metadata.getColumnTypeName( position );
		final int code = metadata.getColumnType( position );
		final int scale = metadata.getScale( position );
		final int precision = metadata.getPrecision( position );
		final int length = getDialect().resolveSqlTypeLength(
				name,
				code,
				precision,
				scale,
				metadata.getColumnDisplaySize( position )
		);
		return new JdbcColumnType( name, code, length, precision, scale );
	}
}
