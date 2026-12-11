package org.hibernate.batch.internal;

import jakarta.persistence.Timeout;
import org.hibernate.Batch;
import org.hibernate.batch.UndefinedBatchSizeException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import java.util.function.Consumer;

/// The options of a [Batch], resolved when the batch is created.
///
/// @param batchSize the number of rows in a chunk, always greater than 1
/// @param statementLimit the maximum number of JDBC statements, always at least 1
/// @param lookupAssociationKeys whether a unique key referenced by an association is
///        looked up in the database instead of being read from an entity argument
/// @param flushEveryChunk whether the session is flushed before every chunk
/// @param chunkTimeout the timeout for the execution of a chunk, or `null` if
///        the timeout of the session applies
/// @param chunkObserver the function called with each chunk, or `null`
///
/// @author Steve Ebersole
record BatchOptions(
		int batchSize,
		int statementLimit,
		boolean lookupAssociationKeys,
		boolean flushEveryChunk,
		Timeout chunkTimeout,
		Consumer<? super Batch.Chunk> chunkObserver) {

	/// Resolve the given options against the given session.
	///
	/// @throws IllegalArgumentException if an option occurs more than once,
	///         or is of an unknown type
	/// @throws UndefinedBatchSizeException if no batch size is defined
	static BatchOptions resolve(Batch.Option[] options, SharedSessionContractImplementor session) {
		Batch.Size size = null;
		Batch.JdbcStatementLimit limit = null;
		Batch.EntityArguments entityArguments = null;
		Batch.Flush flush = null;
		Batch.ChunkTimeout chunkTimeout = null;
		Batch.ChunkObserver chunkObserver = null;
		if ( options != null ) {
			for ( var option : options ) {
				if ( option instanceof Batch.Size sizeOption ) {
					if ( size != null ) {
						throw duplicateOption( "Batch.Size" );
					}
					size = sizeOption;
				}
				else if ( option instanceof Batch.JdbcStatementLimit limitOption ) {
					if ( limit != null ) {
						throw duplicateOption( "Batch.JdbcStatementLimit" );
					}
					limit = limitOption;
				}
				else if ( option instanceof Batch.EntityArguments entityArgumentsOption ) {
					if ( entityArguments != null ) {
						throw duplicateOption( "Batch.EntityArguments" );
					}
					entityArguments = entityArgumentsOption;
				}
				else if ( option instanceof Batch.Flush flushOption ) {
					if ( flush != null ) {
						throw duplicateOption( "Batch.Flush" );
					}
					flush = flushOption;
				}
				else if ( option instanceof Batch.ChunkTimeout chunkTimeoutOption ) {
					if ( chunkTimeout != null ) {
						throw duplicateOption( "Batch.ChunkTimeout" );
					}
					chunkTimeout = chunkTimeoutOption;
				}
				else if ( option instanceof Batch.ChunkObserver chunkObserverOption ) {
					if ( chunkObserver != null ) {
						throw duplicateOption( "Batch.ChunkObserver" );
					}
					chunkObserver = chunkObserverOption;
				}
				else if ( option != null ) {
					throw new IllegalArgumentException( "Unknown Batch.Option: " + option );
				}
			}
		}
		return new BatchOptions(
				resolveBatchSize( size, session ),
				limit == null ? 1 : limit.limit(),
				entityArguments == Batch.EntityArguments.POSSIBLY_UNINITIALIZED,
				flush == Batch.Flush.EVERY_CHUNK,
				chunkTimeout == null ? null : chunkTimeout.timeout(),
				chunkObserver == null ? null : chunkObserver.observer()
		);
	}

	private static IllegalArgumentException duplicateOption(String optionName) {
		return new IllegalArgumentException( optionName + " was specified more than once" );
	}

	private static int resolveBatchSize(Batch.Size size, SharedSessionContractImplementor session) {
		if ( size != null && size.size() > 1 ) {
			return size.size();
		}
		final Integer sessionBatchSize = session.getJdbcBatchSize();
		if ( sessionBatchSize != null && sessionBatchSize > 1 ) {
			return sessionBatchSize;
		}
		final int factoryBatchSize = session.getFactory().getSessionFactoryOptions().getJdbcBatchSize();
		if ( factoryBatchSize > 1 ) {
			return factoryBatchSize;
		}
		throw new UndefinedBatchSizeException(
				"No batch size was specified via 'Batch.Size', and no JDBC batch size is defined"
						+ " for the session or by the setting 'hibernate.jdbc.batch_size'"
		);
	}
}
