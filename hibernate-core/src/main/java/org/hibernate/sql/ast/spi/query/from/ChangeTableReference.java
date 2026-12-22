package org.hibernate.sql.ast.spi.query.from;

import org.hibernate.Internal;
import org.hibernate.dialect.sql.ast.spi.ChangeTableKind;
import org.hibernate.sql.ast.spi.query.MutationStatement;

/// The rows affected by a mutation, exposed as a table in the FROM clause.
@Internal
public final class ChangeTableReference extends NamedTableReference {
	private final ChangeTableKind kind;
	private final MutationStatement mutation;

	public ChangeTableReference(ChangeTableKind kind, MutationStatement mutation, String alias) {
		super( mutation.getTargetTable().getTableExpression(), alias );
		this.kind = kind;
		this.mutation = mutation;
	}

	public ChangeTableKind getKind() {
		return kind;
	}

	public MutationStatement getMutation() {
		return mutation;
	}
}
