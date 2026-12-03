package org.hibernate.action.queue.internal.decompose.entity;

import org.hibernate.AssertionFailure;
import org.hibernate.action.queue.spi.bind.PostExecutionCallback;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.spi.SessionImplementor;

/// Tracks the operations which together write one entity insert or update, and
/// runs the entity's post-execution handling once all of them have executed.
///
/// The operations of one entity are planned individually: they are grouped with
/// the operations of other entities by statement shape, and the groups are
/// ordered by the constraints between them. The operation which a decomposer
/// emits last is therefore not necessarily the one which executes last, and the
/// handling of the entity cannot be tied to any one of them.
///
/// Every operation registered here reports its successful execution, directly
/// or once its JDBC batch has succeeded, through its post-execution callback.
/// The handling runs when the last report arrives, whichever operation that is.
/// The order in which the operations execute is left to the planner. If an
/// operation fails, the handling never runs.
///
/// A fixup operation synthesized while the flush executes is not an operation
/// of this completion; the handling does not wait for it.
///
/// @see PostInsertHandling
/// @see PostUpdateHandling
/// @see org.hibernate.action.queue.internal.decompose.collection.CollectionMutationCompletion
///
/// @since 8.0
/// @author Steve Ebersole
public final class EntityMutationCompletion implements PostExecutionCallback {
	private final PostExecutionCallback completionHandler;

	private int operationCount;
	private int completedOperationCount;
	private boolean sealed;
	private boolean completed;

	public EntityMutationCompletion(PostExecutionCallback completionHandler) {
		this.completionHandler = completionHandler;
	}

	/// Makes the handling of the entity wait for the operation.
	///
	/// A callback already attached to the operation runs before the operation
	/// reports here.
	public void registerOperation(FlushOperation operation) {
		if ( sealed ) {
			throw new AssertionFailure( "Entity mutation is no longer registering operations" );
		}
		operationCount++;
		operation.setPostExecutionCallback( this );
	}

	/// Declares that every operation of the entity has been registered.
	public void seal() {
		if ( sealed ) {
			throw new AssertionFailure( "Entity mutation was already sealed" );
		}
		sealed = true;
	}

	public int getOperationCount() {
		return operationCount;
	}

	public boolean isCompleted() {
		return completed;
	}

	/// Reports the successful execution of one registered operation.
	@Override
	public void handle(SessionImplementor session) {
		if ( !sealed ) {
			throw new AssertionFailure( "Entity operation completed before its mutation was sealed" );
		}
		completedOperationCount++;
		if ( completedOperationCount > operationCount ) {
			throw new AssertionFailure( "Entity mutation completed more operations than were registered" );
		}
		if ( completedOperationCount == operationCount ) {
			completed = true;
			completionHandler.handle( session );
		}
	}
}
