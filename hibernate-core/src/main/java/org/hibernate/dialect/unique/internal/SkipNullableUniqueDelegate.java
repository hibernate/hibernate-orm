package org.hibernate.dialect.unique.internal;

import org.hibernate.Internal;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.UniqueKey;

/// Suppresses unique declarations involving nullable columns when the database
/// cannot provide Hibernate's required null-distinct semantics.
///
/// @author Gavin King
/// @author Steve Ebersole
/// @since 8.0
@Internal
public class SkipNullableUniqueDelegate extends CreateTableUniqueDelegate {
	public SkipNullableUniqueDelegate(Dialect dialect) {
		super( dialect );
	}

	@Override
	public boolean shouldValidateUniqueKey(UniqueKey uniqueKey) {
		return isDeclared( uniqueKey );
	}

	/// The decision shared by DDL generation and schema validation.
	private static boolean isDeclared(UniqueKey uniqueKey) {
		return !uniqueKey.hasNullableColumn();
	}

	@Override
	public String getColumnDefinitionUniquenessFragment(Column column, SqlStringGenerationContext context) {
		return column.isNullable() ? "" : super.getColumnDefinitionUniquenessFragment(column, context);
	}

	@Override
	protected void appendUniqueConstraint(StringBuilder fragment, UniqueKey uniqueKey) {
		if ( isDeclared( uniqueKey ) ) {
			super.appendUniqueConstraint( fragment, uniqueKey );
		}
	}

	@Override
	public String getAlterTableToAddUniqueKeyCommand(UniqueKey uniqueKey, Metadata metadata, SqlStringGenerationContext context) {
		return isDeclared( uniqueKey ) ? super.getAlterTableToAddUniqueKeyCommand( uniqueKey, metadata, context ) : "";
	}

	@Override
	public String getAlterTableToDropUniqueKeyCommand(UniqueKey uniqueKey, Metadata metadata, SqlStringGenerationContext context) {
		return isDeclared( uniqueKey ) ? super.getAlterTableToDropUniqueKeyCommand( uniqueKey, metadata, context ) : "";
	}
}
