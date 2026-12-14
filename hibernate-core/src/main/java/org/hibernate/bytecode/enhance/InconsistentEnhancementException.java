package org.hibernate.bytecode.enhance;

import org.hibernate.bytecode.enhance.spi.EnhancementException;

/// Indicates that classes of a mapping model which are used together
/// were enhanced with options which do not work together, or that only
/// some of them were enhanced.
///
/// The remedy is to enhance all classes of the model with the same options.
///
/// @author Steve Ebersole
/// @since 8.0
public class InconsistentEnhancementException extends EnhancementException {
	public InconsistentEnhancementException(String message) {
		super( message );
	}
}
