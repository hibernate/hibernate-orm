package org.hibernate.sql.ast.spi.query.from;

import jakarta.annotation.Nullable;

import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.Expression;

/**
 * Table reference that matches both an auxiliary table expression
 * (history or audit table) and the current table expression.
 */
public class AuxiliaryTableReference extends NamedTableReference {
	private final String currentTableExpression;
	private @Nullable Expression ownerRevision;

	public AuxiliaryTableReference(
			String auxiliaryTableExpression,
			String currentTableExpression,
			String identificationVariable) {
		super( auxiliaryTableExpression, identificationVariable );
		this.currentTableExpression = currentTableExpression;
	}

	public AuxiliaryTableReference(
			String auxiliaryTableExpression,
			String currentTableExpression,
			String identificationVariable,
			boolean isOptional) {
		super( auxiliaryTableExpression, identificationVariable, isOptional );
		this.currentTableExpression = currentTableExpression;
	}

	/** The revision of the owner at which this table is read in an all-revisions query. */
	public @Nullable Expression getOwnerRevision() {
		return ownerRevision;
	}

	public void setOwnerRevision(Expression ownerRevision) {
		this.ownerRevision = ownerRevision;
	}

	@Override
	public TableReference getTableReference(
			NavigablePath navigablePath,
			String tableExpression,
			boolean resolve) {
		return currentTableExpression.equals( tableExpression )
				? this
				: super.getTableReference( navigablePath, tableExpression, resolve );
	}

	@Override
	public TableReference resolveTableReference(
			NavigablePath navigablePath,
			String tableExpression) {
		return currentTableExpression.equals( tableExpression )
				? this
				: super.resolveTableReference( navigablePath, tableExpression );
	}

	@Override
	public boolean containsAffectedTableName(String requestedName) {
		return super.containsAffectedTableName( requestedName )
			|| currentTableExpression.equals( requestedName );
	}
}
