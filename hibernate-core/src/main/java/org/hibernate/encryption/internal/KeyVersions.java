package org.hibernate.encryption.internal;

import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.KeyManagementService;

/// The version numbers used by both SQL generation and schema management.
/// Obtaining them never requires a tenant identifier or key material.
public record KeyVersions(int current, @Nullable Integer next) {
	public KeyVersions(KeyManagementService kms) {
		this( kms.getCurrentVersion(), kms.getNextVersion() );
	}

	public KeyVersions {
		if ( current < 1 || current > 255 || next != null && ( next < 1 || next > 255 ) ) {
			throw new MappingException( "Invalid encryption key version" );
		}
		if ( next != null && current == next ) {
			throw new MappingException( "The two encryption keys must have distinct versions" );
		}
	}
}
