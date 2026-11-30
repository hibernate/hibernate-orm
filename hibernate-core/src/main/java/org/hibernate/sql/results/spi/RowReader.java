package org.hibernate.sql.results.spi;

import java.util.List;

import org.hibernate.engine.spi.EntityKey;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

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

	/**
	 * Called at the end of processing all rows
	 */
	void finishUp(RowProcessingState processingState);

	@Nullable EntityKey resolveSingleResultEntityKey(RowProcessingState rowProcessingState);

	boolean hasCollectionInitializers();

}
