package org.hibernate.engine.extension.internal;

import java.util.Map;

import org.hibernate.engine.extension.spi.Extension;

/// Internal registration owner supplying the immutable integration handoff.
///
/// @author Steve Ebersole
public interface ExtensionSnapshotSource {
	Map<Class<? extends Extension>, Extension> snapshotExtensions();
}
