package org.hibernate.dialect.schema.spi;

import jakarta.annotation.Nullable;

import org.hibernate.SPI;
import org.hibernate.dialect.Dialect;

import static java.util.Objects.requireNonNull;
import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Supplies index creation grammar and name qualification policy.
///
/// Consume rendered [IndexColumn] views without retaining the request or
/// depending on mutable mapping objects.
///
/// @author Steve Ebersole
/// @since 8.0
/// @see Dialect#getIndexDdlSupport()
@SPI({ USE, IMPLEMENT, SUPPLY })
public interface IndexDdlSupport {
	default String createCommand(IndexDdlRequest request) {
		return requireNonNull( request ).unique() ? "create unique index" : "create index";
	}

	default String createTail(IndexDdlRequest request) {
		requireNonNull( request );
		return "";
	}

	/// Request online removal where the database supports it.
	default String dropIndexCommand(String table, String name, String qualifiedName, boolean online) {
		return "drop index " + qualifiedName;
	}

	/// A query taking the rendered table name and returning whether the database
	/// supports online index DDL for this table. Omit for unconditional grammar.
	default @Nullable String onlineIndexQuery() {
		return null;
	}

	/// A query taking the qualified index name and returning whether a previous
	/// build completed. Omit if failed builds leave no index behind.
	default @Nullable String indexValidityQuery() {
		return null;
	}

	default IndexNameQualification nameQualification() {
		return IndexNameQualification.QUALIFIED;
	}
}
