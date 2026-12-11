package org.hibernate;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.Parameter;
import jakarta.persistence.Timeout;

import java.util.OptionalInt;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/// Executes a single HQL or criteria insert, update, or delete statement many
/// times, once for each of a series of parameter sets called _rows_, sending
/// the rows to the database in JDBC batches.
///
/// An insert statement may have an `on conflict` clause, and so a batch may be
/// used to upsert many rows.
///
/// A `Batch` is obtained from a session by calling
/// [SharedSessionContract#createBatch(String, Option...)] or
/// [SharedSessionContract#createBatch(jakarta.persistence.criteria.CriteriaStatement, Option...)].
/// The statement is completely validated when the batch is created.
///
/// ```java
/// try ( var batch = session.createBatch(
///         "update Book set price = :price where isbn = :isbn",
///         new Batch.Size( 500 ) ) ) {
///     for ( var change : changes ) {
///         batch.add( row -> row
///                 .setParameter( "price", change.price() )
///                 .setParameter( "isbn", change.isbn() ) );
///     }
///     batch.execute();
/// }
/// ```
///
/// ## Sending rows
///
/// Rows are sent to the database in _chunks_ of the batch size. A chunk is sent
/// as soon as it is full, that is, by the call to [#add] which adds its last
/// row. The call to [#execute()] sends any remaining rows. So SQL is executed,
/// and might fail, before `execute()` is called.
///
/// A row which has been added but not yet sent is not visible to any other
/// operation performed via the session.
///
/// By default, pending changes to entities are flushed only once, before the
/// first chunk is sent, and according to the flush mode of the session. A
/// change made to an entity after that is not flushed before a later chunk is
/// sent. So if rows of the batch depend on changes to entities made while the
/// rows are being added, call [Session#flush()] explicitly, or specify
/// [Flush#EVERY_CHUNK].
///
/// ## Lifecycle
///
/// A batch may be used only once, and only within the transaction in which it
/// was created. It ends when [#execute()] or [#close()] is called, or when a
/// chunk fails. An attempt to commit the transaction while a batch is still
/// open results in an exception and the rollback of the transaction. Closing
/// the session while a batch is still open abandons the work of the
/// transaction, including any rows of the batch which were already sent.
///
/// ## Parameter types
///
/// The type of every parameter is determined from the statement when the batch
/// is created, and never from the values bound to it. If the type of a parameter
/// cannot be determined from its position in the statement, the batch cannot be
/// created. In HQL, such a parameter may be given a type using `cast()`. An
/// argument of a parameter typed by a `cast()` is bound according to its own
/// type, and the target type of the cast is used to bind a null argument.
///
/// ## Failure
///
/// If the database rejects a chunk, the batch ends, the transaction is marked
/// for rollback, and a [org.hibernate.batch.BatchExecutionException] is thrown.
///
/// @apiNote A `Batch` is not a query. It has nothing in common with
///          [org.hibernate.query.MutationQuery] except for the statements it
///          accepts.
///
/// @see SharedSessionContract#createBatch(String, Option...)
///
/// @since 8.1
///
/// @author Steve Ebersole
@Incubating(since = "8.1")
public interface Batch extends AutoCloseable {

	/// Bind the parameters of one row, and add the row to this batch.
	///
	/// The given function is called immediately, and must set every parameter
	/// of the statement. If the function throws an exception, or fails to set a
	/// parameter, the row is discarded, but this batch remains usable.
	///
	/// If the row completes a chunk, the chunk is sent to the database.
	///
	/// @param binder a function which sets the parameters of the row
	///
	/// @return `this`, for method chaining
	///
	/// @throws IllegalStateException if this batch has ended, if the function
	///         did not set every parameter, or if the function ended this batch
	/// @throws IllegalArgumentException if a parameter was set to a value which
	///         is not acceptable, for example, to multiple values, or to an
	///         entity which does not have a required unique key available
	/// @throws org.hibernate.batch.BatchExecutionException if a chunk was sent
	///         and failed
	@Nonnull
	Batch add(@Nonnull Consumer<? super Row> binder);

	/// Add one row for each of the given items, in iteration order, as if by
	/// calling [#add] for each item.
	///
	/// If an exception occurs, it is propagated and the remaining items are not
	/// added.
	///
	/// @param items the items, each of which supplies the values of one row
	/// @param binder a function which sets the parameters of a row from an item
	///
	/// @return `this`, for method chaining
	@Nonnull
	<T> Batch addAll(@Nonnull Iterable<? extends T> items, @Nonnull BiConsumer<? super Row, ? super T> binder);

	/// Send any rows which have not yet been sent to the database, and end
	/// this batch.
	///
	/// If no row was ever added, nothing is sent.
	///
	/// @return the outcome of the whole batch, including rows sent by earlier
	///         calls to [#add]
	///
	/// @throws IllegalStateException if this batch has ended
	/// @throws org.hibernate.batch.BatchExecutionException if the chunk failed
	@Nonnull
	BatchResult execute();

	/// End this batch, discarding any rows which have not yet been sent to the
	/// database. Rows which were already sent are not affected.
	///
	/// Does nothing if this batch has already ended.
	@Override
	void close();

	/// Allows the parameters of one row of a [Batch] to be set.
	///
	/// An instance is passed to the function given to [Batch#add] and must not
	/// be used after that function returns.
	///
	/// Every value is validated against the type of its parameter, which was
	/// determined when the batch was created. Setting a parameter more than once
	/// keeps the last value.
	interface Row {
		/// Set the value of the named parameter for this row.
		///
		/// @param name the name of the parameter
		/// @param value the value, which may be `null`
		///
		/// @return `this`, for method chaining
		@Nonnull
		Row setParameter(@Nonnull String name, @Nullable Object value);

		/// Set the value of the ordinal parameter for this row.
		///
		/// @param position the label of the ordinal parameter
		/// @param value the value, which may be `null`
		///
		/// @return `this`, for method chaining
		@Nonnull
		Row setParameter(int position, @Nullable Object value);

		/// Set the value of the given parameter for this row.  This form is used with
		/// criteria parameter references created using
		/// [jakarta.persistence.criteria.CriteriaBuilder#parameter(Class)].
		///
		/// @param parameter a parameter of the criteria statement
		/// @param value the value, which may be `null`
		///
		/// @return `this`, for method chaining
		///
		/// @throws IllegalArgumentException if the given parameter is not a
		///         parameter of the statement
		@Nonnull
		<T> Row setParameter(@Nonnull Parameter<T> parameter, @Nullable T value);
	}

	/// An option which may be passed when a [Batch] is created.
	///
	/// @apiNote Batch options are unrelated to the options accepted by queries
	///          and statements.
	///
	/// @see Size
	/// @see JdbcStatementLimit
	/// @see EntityArguments
	/// @see Flush
	/// @see ChunkTimeout
	/// @see ChunkObserver
	interface Option {
	}

	/// Specifies the batch size, that is, the maximum number of rows sent to
	/// the database in one JDBC batch.
	///
	/// A size of 1 means that no size is specified by this option. In that
	/// case the JDBC batch size of the session is used, and if no JDBC batch
	/// size is defined for the session either, an
	/// [org.hibernate.batch.UndefinedBatchSizeException] is thrown.
	///
	/// @param size the batch size, which must be positive
	///
	/// @see SharedSessionContract#setJdbcBatchSize(Integer)
	/// @see org.hibernate.cfg.BatchSettings#STATEMENT_BATCH_SIZE
	record Size(int size) implements Option {
		/// @throws IllegalArgumentException if the size is not positive
		public Size {
			if ( size <= 0 ) {
				throw new IllegalArgumentException( "Batch size must be positive: " + size );
			}
		}
	}

	/// Specifies whether an entity passed as the argument of a parameter might
	/// be an uninitialized proxy.
	///
	/// This option matters only when the statement compares a parameter with
	/// an association which references a unique key of the associated entity
	/// other than its primary key.
	enum EntityArguments implements Option {
		/// Every entity passed as the argument of a parameter is initialized.
		/// A row with an argument which does not have the required unique key
		/// available is rejected by [Batch#add] with an
		/// [IllegalArgumentException]. This is the default.
		INITIALIZED,
		/// An entity passed as the argument of a parameter might be an
		/// uninitialized proxy. The unique key is looked up in the database,
		/// by a subquery, for every row.
		POSSIBLY_UNINITIALIZED
	}

	/// Specifies when pending changes to entities are flushed to the database
	/// while the rows of the batch are being sent.
	///
	/// This option has no effect for a [StatelessSession], which never has
	/// pending changes to entities.
	enum Flush implements Option {
		/// The session is flushed before the first chunk is sent, if required
		/// by the flush mode of the session, exactly as it would be before
		/// the statement was executed as a query. It is not flushed before
		/// any later chunk. This is the default.
		FIRST_CHUNK,
		/// The session is flushed before every chunk is sent, regardless of
		/// the flush mode of the session. Each flush checks every entity
		/// associated with the session for changes, so this can be costly
		/// for a session with many entities.
		EVERY_CHUNK
	}

	/// Specifies a timeout for the execution of each chunk of the batch.
	///
	/// The timeout applies separately to each execution of a JDBC batch, and
	/// not to the batch as a whole. So a batch with many chunks may take much
	/// longer than the timeout. When a statement translates to several JDBC
	/// statements, the timeout applies to the JDBC batch of each of them.
	///
	/// By default, the timeout of the session applies, if it has one.
	///
	/// @apiNote The timeout is passed to the JDBC driver, with a granularity
	///          of seconds, and its precise effect on the execution of a JDBC
	///          batch depends on the driver.
	///
	/// @param timeout the timeout
	///
	/// @see java.sql.Statement#setQueryTimeout(int)
	record ChunkTimeout(@Nonnull Timeout timeout) implements Option {
		/// @throws IllegalArgumentException if the timeout is `null`
		public ChunkTimeout {
			if ( timeout == null ) {
				throw new IllegalArgumentException( "Timeout must not be null" );
			}
		}
	}

	/// Specifies a function which is called with the outcome of each chunk
	/// of the batch.  This allows the number of rows affected by each individual
	/// row of the batch to be observed, without the outcome of every row
	/// being held in memory.
	///
	/// The function is called once for each chunk, immediately after the
	/// chunk was sent to the database successfully, and before the call to
	/// [Batch#add] or [Batch#execute()] which sent the chunk returns. It is
	/// not called for a chunk which failed.
	///
	/// If the function throws an exception, the exception is propagated to
	/// the caller of [Batch#add] or [Batch#execute()]. The rows of the chunk
	/// were already sent, and are counted in the result of the batch.
	///
	/// The function may not add rows to the batch nor execute it: a call to
	/// [Batch#add], [Batch#addAll] or [Batch#execute()] made by the function
	/// throws an [IllegalStateException]. It may [close][Batch#close()] the
	/// batch.
	///
	/// A statement translates to several JDBC statements only when that is
	/// allowed by a [JdbcStatementLimit]. In that case the function is still
	/// called once for each chunk, after the JDBC batch of every JDBC
	/// statement was executed, and the count reported for a row is a sum
	/// over the same JDBC statements which contribute to
	/// [BatchResult#getRowsAffected()].
	///
	/// The count of a row is unavailable if the JDBC driver did not report
	/// one for it. If the JDBC driver returns a number of update counts
	/// different to the number of rows in the chunk, the counts cannot be
	/// matched to rows, and so the count of every row of that chunk is
	/// unavailable.
	///
	/// @param observer the function to call with each chunk
	///
	/// @see Chunk
	/// @see JdbcStatementLimit
	record ChunkObserver(@Nonnull Consumer<? super Chunk> observer) implements Option {
		/// @throws IllegalArgumentException if the function is `null`
		public ChunkObserver {
			if ( observer == null ) {
				throw new IllegalArgumentException( "Observer must not be null" );
			}
		}
	}

	/// The outcome of one chunk of a [Batch] which was sent to the database
	/// successfully.
	///
	/// An instance is passed to the function given by a [ChunkObserver] and
	/// must not be used after that function returns.
	///
	/// @see ChunkObserver
	interface Chunk {
		/// The position within the batch of the first row of this chunk,
		/// where the first row added to the batch has position 0.
		long getFirstRow();

		/// The number of rows in this chunk.
		int getRowCount();

		/// The number of rows in the database affected by the given row of
		/// this chunk.
		///
		/// When the statement translates to several JDBC statements, as
		/// allowed by a [JdbcStatementLimit], this is a sum over the same
		/// JDBC statements which contribute to
		/// [BatchResult#getRowsAffected()].
		///
		/// @param row the position of the row within this chunk, from 0 to
		///        [#getRowCount()] - 1
		///
		/// @return the number of rows affected, or an empty optional if the
		///         JDBC driver did not report a count for the row
		///
		/// @throws IndexOutOfBoundsException if there is no such row
		@Nonnull
		OptionalInt getRowsAffected(int row);
	}

	/// Allows a statement which translates to more than one JDBC statement to
	/// be batched, and specifies the maximum number of JDBC statements.
	///
	/// By default, a batch may be created only for a statement which
	/// translates to exactly one JDBC statement. A limit of 1 is the same as
	/// not passing this option.
	///
	/// When a statement translates to several JDBC statements, each JDBC
	/// statement gets its own JDBC batch, and for each chunk the JDBC batches
	/// are executed one after the other. So every row of the chunk is
	/// processed by the first JDBC statement before any row is processed by
	/// the second.
	///
	/// This is **not** the same as executing the statement once for each
	/// row. The outcome may be different if the restriction of the statement
	/// depends on data which the statement itself changes, since then a row
	/// might not see the effect of an earlier row of the same chunk. Only use
	/// this option when the rows of the batch do not affect one another.
	///
	/// @apiNote Not every statement which translates to several JDBC
	///          statements may be batched. In particular, a statement which is
	///          executed via a temporary table may not be batched.
	///
	/// @param limit the maximum number of JDBC statements, which must be
	///        positive
	record JdbcStatementLimit(int limit) implements Option {
		/// @throws IllegalArgumentException if the limit is not positive
		public JdbcStatementLimit {
			if ( limit <= 0 ) {
				throw new IllegalArgumentException( "JDBC statement limit must be positive: " + limit );
			}
		}
	}
}
