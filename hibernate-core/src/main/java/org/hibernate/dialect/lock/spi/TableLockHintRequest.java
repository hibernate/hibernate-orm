package org.hibernate.dialect.lock.spi;

import jakarta.persistence.Timeout;
import jakarta.annotation.Nullable;

import org.hibernate.SPI;
import org.hibernate.dialect.sql.ast.spi.MutationKind;

/// Read-only context for rendering a lock hint for a table-expression
/// fragment. The expression identifies the physical table being locked; it
/// does not determine where the rendered hint is placed relative to an alias.
///
/// @see TableLockHintRenderer
///
/// @since 8.0
/// @author Steve Ebersole
@SPI
public interface TableLockHintRequest {
	/// The focused pessimistic lock kind.
	PessimisticLockKind lockKind();

	/// The effective lock timeout.
	Timeout timeout();

	/// The physical table-expression fragment for which the hint is rendered.
	String tableExpression();

	/// The bulk mutation whose matching rows are being locked, or `null` for
	/// an ordinary pessimistic-lock request. Matching-row selections use
	/// [MutationKind#UPDATE] or [MutationKind#DELETE].
	///
	/// @since 9.0
	default @Nullable MutationKind mutationKind() {
		return null;
	}
}
