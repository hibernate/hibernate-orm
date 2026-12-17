package org.hibernate.dialect.schema.spi;

import jakarta.annotation.Nullable;

import org.hibernate.SPI;

import static java.util.Objects.requireNonNull;
import static org.hibernate.SPI.Role.IMPLEMENT;

/// Provider base forwarding index DDL policy to a stable delegate.
///
/// @author Steve Ebersole
/// @since 8.0
@SPI(IMPLEMENT)
public abstract class DelegatingIndexDdlSupport implements IndexDdlSupport {
	private final IndexDdlSupport delegate;

	@SPI(IMPLEMENT)
	protected DelegatingIndexDdlSupport(IndexDdlSupport delegate) {
		this.delegate = requireNonNull( delegate );
	}

	@Override public String createCommand(IndexDdlRequest request) { return delegate.createCommand( request ); }
	@Override public String createTail(IndexDdlRequest request) { return delegate.createTail( request ); }
	@Override public @Nullable String onlineIndexQuery() { return delegate.onlineIndexQuery(); }
	@Override public @Nullable String indexValidityQuery() { return delegate.indexValidityQuery(); }
	@Override
	public String dropIndexCommand(String table, String name, String qualifiedName, boolean online) {
		return delegate.dropIndexCommand( table, name, qualifiedName, online );
	}
	@Override public IndexNameQualification nameQualification() { return delegate.nameQualification(); }
}
