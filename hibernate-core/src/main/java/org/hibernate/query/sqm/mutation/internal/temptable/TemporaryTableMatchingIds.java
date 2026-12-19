package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.persister.state.spi.MatchingIdTable;

/// The id table of a mutation query.
///
/// @author Gavin King
record TemporaryTableMatchingIds(
		TemporaryTable idTable,
		Function<SharedSessionContractImplementor, String> sessionUidAccess)
		implements MatchingIdTable {

	@Nonnull
	@Override
	public String getTableName() {
		return idTable.getQualifiedTableName();
	}

	@Nonnull
	@Override
	public List<String> getIdColumnNames() {
		final var sessionUidColumn = idTable.getSessionUidColumn();
		final List<String> columns = new ArrayList<>();
		for ( var column : idTable.getColumns() ) {
			if ( column != sessionUidColumn ) {
				columns.add( column.getColumnName() );
			}
		}
		return columns;
	}

	@Nullable
	@Override
	public String getSessionUidColumnName() {
		final var column = idTable.getSessionUidColumn();
		return column == null ? null : column.getColumnName();
	}

	@Nullable
	@Override
	public JdbcMapping getSessionUidJdbcMapping() {
		final var column = idTable.getSessionUidColumn();
		return column == null ? null : column.getJdbcMapping();
	}

	@Nullable
	@Override
	public Object getSessionUid(@Nonnull SharedSessionContractImplementor session) {
		return idTable.getSessionUidColumn() == null ? null
				: UUID.fromString( sessionUidAccess.apply( session ) );
	}
}
