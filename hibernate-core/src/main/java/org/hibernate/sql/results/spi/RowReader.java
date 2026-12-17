package org.hibernate.sql.results.spi;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.engine.spi.EntityKey;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * Coordinates the process of reading a single result values row
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface RowReader<R> {
	/**
	 * The type actually returned from this reader's {@link #readRow} call,
	 * accounting for any transformers.
	 * <p>
	 * May be {@code null} to indicate that no transformation is applied.
	 * <p>
	 * Ultimately intended for use in comparing values that are being de-duplicated
	 */
	Class<R> getDomainResultResultJavaType();

	/**
	 * The individual JavaType for each DomainResult
	 */
	List<JavaType<?>> getResultJavaTypes();

	int getInitializerCount();

	/**
	 * Called before reading the first row.
	 */
	void startLoading(RowProcessingState processingState);

	/**
	 * The actual coordination of reading a row
	 */
	R readRow(RowProcessingState processingState);

	/// Load fetches from a repeated JDBC row without producing another query result.
	default void readCollectionFetchRow(RowProcessingState processingState) {
		readRow( processingState );
	}

	/// Load the current row, assembling a result only when its entity keys have
	/// not been seen before. A row whose selected entities are all null is kept.
	default boolean readMergedRow(
			RowProcessingState processingState,
			Set<Object> entityKeys,
			Consumer<R> resultConsumer
	) {
		final var keys = resolveResultEntityKeys( processingState );
		final boolean added = keys == null || entityKeys.add( keys );
		if ( added ) {
			resultConsumer.accept( readRow( processingState ) );
		}
		else {
			readCollectionFetchRow( processingState );
		}
		return added;
	}

	/// Load the current row, assembling a result only when no earlier row had
	/// the same selected values, as for a `distinct` query whose rows are made
	/// distinct in memory, since they also hold the elements of the collections
	/// it fetches. The selected values are compared before the result is
	/// instantiated or transformed, since a result is then a new object, and
	/// so the arguments of an instantiation are compared.
	default boolean readDistinctRow(
			RowProcessingState processingState,
			Set<Object> distinctResults,
			Consumer<R> resultConsumer
	) {
		final R result = readRow( processingState );
		final boolean added = distinctResults.add( result );
		if ( added ) {
			resultConsumer.accept( result );
		}
		return added;
	}

	/**
	 * Called at the end of processing all rows
	 */
	void finishUp(RowProcessingState processingState);

	@Nullable EntityKey resolveSingleResultEntityKey(RowProcessingState rowProcessingState);

	/// Resolve the keys of the entities which belong to the result of the current
	/// JDBC row, without reading the row. Rows with equal keys repeat the same
	/// entities, and differ only in the elements of fetched collections.
	///
	/// @return an object holding the keys, or `null` if no entity belongs to the result,
	///         or if every entity which belongs to it is null
	default @Nullable Object resolveResultEntityKeys(@Nonnull RowProcessingState rowProcessingState) {
		return resolveSingleResultEntityKey( rowProcessingState );
	}

	boolean hasCollectionInitializers();

}
