package org.hibernate.bytecode.enhance.internal.bytebuddy;

import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.implementation.MethodCall;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static org.hibernate.bytecode.enhance.spi.EnhancerConstants.TRACKER_COMPOSITE_CALL_OWNERS;

/// Notifies the owners of an enhanced embeddable of a change by a virtual call to
/// `$$_hibernate_callOwners()`, rather than by reading the owner tracker field of
/// the class declaring the enhanced code. An embeddable subclass has its own owner
/// tracker field, and the owners are registered there by its `$$_hibernate_setOwner()`,
/// so code inherited from an embeddable superclass must reach the subclass field.
final class CompositeOwnerNotification {

	private CompositeOwnerNotification() {
	}

	/// Notify the owners of the given embeddable that the whole embeddable changed,
	/// and then execute the given write to one of its fields.
	static Implementation beforeWrite(Implementation write) {
		return MethodCall.invoke( named( TRACKER_COMPOSITE_CALL_OWNERS ) )
				.with( "" )
				.andThen( write );
	}

	/// Implement `CompositeOwner.$$_hibernate_trackChange()` for an embeddable which
	/// owns another embeddable, notifying its owners that the given attribute changed.
	static Implementation trackChange() {
		return MethodCall.invoke( named( TRACKER_COMPOSITE_CALL_OWNERS ) )
				.withArgument( 0 );
	}
}
