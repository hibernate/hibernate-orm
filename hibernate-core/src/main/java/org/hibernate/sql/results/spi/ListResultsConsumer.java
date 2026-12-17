package org.hibernate.sql.results.spi;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.hibernate.HibernateException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.ResultListTransformer;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.sql.results.jdbc.spi.JdbcValues;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingOptions;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.spi.EntityJavaType;
import org.hibernate.type.spi.TypeConfiguration;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * ResultsConsumer for creating a List of results
 *
 * @author Steve Ebersole
 */
public class ListResultsConsumer<R> implements ResultsConsumer<List<R>, R> {

	/**
	 * Let's be reasonable: a row estimate greater than 8k rows is probably either a misestimate or a bug,
	 * so let's set {@code 2^13} which is a bit above 8k as maximum collection size.
	 */
	private static final int INITIAL_COLLECTION_SIZE_LIMIT = 1 << 13;

	private static final ListResultsConsumer<?> NEVER_DE_DUP_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.NEVER );
	private static final ListResultsConsumer<?> IGNORE_DUP_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.NONE );
	private static final ListResultsConsumer<?> DE_DUP_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.FILTER );
	private static final ListResultsConsumer<?> ERROR_DUP_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.ASSERT );
	private static final ListResultsConsumer<?> MERGE_DUP_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.MERGE );
	private static final ListResultsConsumer<?> DISTINCT_CONSUMER = new ListResultsConsumer<>( UniqueSemantic.DISTINCT );

	@SuppressWarnings("unchecked")
	public static <R> ListResultsConsumer<R> instance(UniqueSemantic uniqueSemantic) {
		return (ListResultsConsumer<R>) switch ( uniqueSemantic ) {
			case ASSERT -> ERROR_DUP_CONSUMER;
			case FILTER -> DE_DUP_CONSUMER;
			case NEVER -> NEVER_DE_DUP_CONSUMER;
			case MERGE -> MERGE_DUP_CONSUMER;
			case DISTINCT -> DISTINCT_CONSUMER;
			default -> IGNORE_DUP_CONSUMER;
		};
	}

	/**
	 * Ways this consumer can handle in-memory row de-duplication
	 */
	public enum UniqueSemantic {
		/**
		 * Apply no in-memory de-duplication
		 */
		NONE,

		/**
		 * Apply in-memory de-duplication, removing rows already part of the results
		 */
		FILTER,

		/**
		 * Apply in-memory duplication checks, throwing a HibernateException when duplicates are found
		 */
		ASSERT,

		/**
		 * Never apply unique handling.  E.g. for NativeQuery.  Whereas {@link #NONE} can be adjusted,
		 * NEVER will never apply unique handling
		 */
		NEVER,

		/**
		 * Apply no in-memory de-duplication, just as for {@link #NONE}, since
		 * each row of a query is a result, even when it repeats an entity
		 *
		 * @deprecated Use {@link #NONE}
		 */
		@Deprecated(since = "8.1", forRemoval = true)
		ALLOW,

		/**
		 * A row which repeats the entities of an earlier row, and so only holds
		 * further elements of the fetched collections of those entities, is
		 * merged into the result of the earlier row, whatever the result type
		 */
		MERGE,

		/**
		 * A row whose selected values are equal to those of an earlier row is
		 * not a result, as for a {@code distinct} query which fetches a
		 * collection, whose rows are not distinct in the database, since they
		 * also hold the elements of the collection. The selected values are
		 * compared before a result is instantiated or transformed.
		 */
		DISTINCT
	}

	private final UniqueSemantic uniqueSemantic;

	public ListResultsConsumer(UniqueSemantic uniqueSemantic) {
		this.uniqueSemantic = uniqueSemantic;
	}

	private static class Results<R> {
		private final ArrayList<R> results;
		private final JavaType<R> resultJavaType;

		public Results(JavaType<R> resultJavaType, int initialSize) {
			this.resultJavaType = resultJavaType;
			this.results = initialSize > 0 ? new ArrayList<>( initialSize ) : new ArrayList<>();
		}

		public boolean addUnique(R result) {
			for ( int i = 0; i < results.size(); i++ ) {
				if ( resultJavaType.areEqual( results.get( i ), result ) ) {
					return false;
				}
			}
			results.add( result );
			return true;
		}

		public void add(R result) {
			results.add( result );
		}

		public List<R> getResults() {
			return results;
		}
	}

	private static class EntityResult<R> extends Results<R> {
		private static final Object DUMP_VALUE = new Object();

		private final IdentityHashMap<R, Object> added;

		public EntityResult(JavaType<R> resultJavaType, int initialSize) {
			super( resultJavaType, initialSize );
			added = initialSize > 0 ? new IdentityHashMap<>( initialSize ) : new IdentityHashMap<>();
		}

		public boolean addUnique(R result) {
			if ( added.put( result, DUMP_VALUE ) == null ) {
				super.add( result );
				return true;
			}
			return false;
		}
	}

	@Override
	public List<R> consume(
			JdbcValues jdbcValues,
			SharedSessionContractImplementor session,
			JdbcValuesSourceProcessingOptions processingOptions,
			JdbcValuesSourceProcessingState jdbcValuesSourceProcessingState,
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader) {
		rowReader.startLoading( rowProcessingState );

		RuntimeException ex = null;
		final var persistenceContext = session.getPersistenceContextInternal();
		persistenceContext.beforeLoad();
		persistenceContext.getLoadContexts().register( jdbcValuesSourceProcessingState );
		try {
			final var domainResultJavaType = resolveDomainResultJavaType(
					rowReader.getDomainResultResultJavaType(),
					rowReader.getResultJavaTypes(),
					session.getTypeConfiguration()
			);

			final boolean isEntityResultType = domainResultJavaType instanceof EntityJavaType;
			final int initialCollectionSize = Math.min( jdbcValues.getResultCountEstimate(), INITIAL_COLLECTION_SIZE_LIMIT );
			final var results = createResults( isEntityResultType, domainResultJavaType, initialCollectionSize );
			final int rowIdentifierPosition = jdbcValues.getValuesMapping().getResultRowIdentifierPosition();
			// The results of a distinct query are its distinct selections, and
			// not its rows, even when its rows are identified
			final int readRows = rowIdentifierPosition < 0 || uniqueSemantic == UniqueSemantic.DISTINCT
					? readRows( rowProcessingState, rowReader, isEntityResultType, results )
					: readResultRows( rowProcessingState, rowReader, results );
			if ( readRows > 1 ) {
				jdbcValuesSourceProcessingState.registerSubselects();
			}
			rowReader.finishUp( rowProcessingState );
			jdbcValuesSourceProcessingState.finishUp();
			return transformList( rowProcessingState, results );
		}
		catch (RuntimeException e) {
			ex = e;
		}
		finally {
			try {
				jdbcValues.finishUp( session );
				persistenceContext.afterLoad();
				persistenceContext.getLoadContexts().deregister( jdbcValuesSourceProcessingState );
				persistenceContext.initializeNonLazyCollections();
			}
			catch (RuntimeException e) {
				if ( ex != null ) {
					ex.addSuppressed( e );
				}
				else {
					ex = e;
				}
			}
			finally {
				if ( ex != null ) {
					throw ex;
				}
			}
		}
		throw new IllegalStateException( "Should not reach this" );
	}

	private static <R> List<R> transformList(ExecutionContext executionContext, Results<R> results) {
		final ResultListTransformer<R> transformer = getResultListTransformer( executionContext );
		return transformer == null ? results.getResults() : transformer.transformList( results.getResults() );
	}

	@Override
	public boolean supportsDeferredResultFinalization() {
		return true;
	}

	@Override
	public List<R> finishResult(List<R> result, ExecutionContext executionContext) {
		final ResultListTransformer<R> transformer = getResultListTransformer( executionContext );
		return transformer == null ? result : transformer.transformList( result );
	}

	@SuppressWarnings("unchecked")
	private static <R> ResultListTransformer<R> getResultListTransformer(ExecutionContext executionContext) {
		return (ResultListTransformer<R>) executionContext.getQueryOptions().getResultListTransformer();
	}

	private Results<R> createResults(
			boolean isEntityResultType,
			JavaType<R> domainResultJavaType,
			int initialCollectionSize) {
		// only these ever add an entity uniquely
		return isEntityResultType
			&& ( uniqueSemantic == UniqueSemantic.FILTER || uniqueSemantic == UniqueSemantic.MERGE )
				? new EntityResult<>( domainResultJavaType, initialCollectionSize )
				: new Results<>( domainResultJavaType, initialCollectionSize );
	}

	private int readRows(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			boolean isEntityResultType,
			Results<R> results) {
		return switch ( uniqueSemantic ) {
			case FILTER ->
					readUnique( rowProcessingState, rowReader, results );
			case ASSERT -> rowReader.hasCollectionInitializers()
					? readUnique( rowProcessingState, rowReader, results )
					: readUniqueAssert( rowProcessingState, rowReader, results );
			// A tuple transformer is called once for each result, and so the rows
			// of a fetched collection are merged before the result is transformed
			case MERGE -> isEntityResultType
					&& ( rowProcessingState.getQueryOptions().getTupleTransformer() == null
							|| !rowReader.hasCollectionInitializers() )
					? readUnique( rowProcessingState, rowReader, results )
					: rowReader.hasCollectionInitializers()
							? readMerged( rowProcessingState, rowReader, results )
							: read( rowProcessingState, rowReader, results );
			// The rows of a query which fetches no collection are distinct already
			case DISTINCT -> rowReader.hasCollectionInitializers()
					? readDistinct( rowProcessingState, rowReader, results )
					: read( rowProcessingState, rowReader, results );
			// Each row of the query is a result, even when a join of the query repeats
			// an entity, since a join works just as it does in SQL
			case NONE, NEVER, ALLOW ->
					read( rowProcessingState, rowReader, results );
		};
	}

	private static <R> int read(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			Results<R> results) {
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			results.add( rowReader.readRow( rowProcessingState ) );
			rowProcessingState.finishRowProcessing( true );
			readRows++;
		}
		return readRows;
	}

	private int readResultRows(
			@Nonnull RowProcessingState rowProcessingState,
			@Nonnull RowReader<R> rowReader,
			@Nonnull Results<R> results) {
		// Each row of the query is a result, even when a join of the query repeats
		// an entity, and the rows which fetched collections add to it are merged
		final var identifiers = new HashSet<>();
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			final boolean added;
			if ( identifiers.add( rowProcessingState.getResultRowIdentifier() ) ) {
				results.add( rowReader.readRow( rowProcessingState ) );
				added = true;
			}
			else {
				rowReader.readCollectionFetchRow( rowProcessingState );
				added = false;
			}
			rowProcessingState.finishRowProcessing( added );
			readRows++;
		}
		return readRows;
	}

	private static <R> int readMerged(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			Results<R> results) {
		final var entityKeys = new HashSet<Object>();
		final Consumer<R> addResult = results::add;
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			final boolean added = rowReader.readMergedRow( rowProcessingState, entityKeys, addResult );
			rowProcessingState.finishRowProcessing( added );
			readRows++;
		}
		return readRows;
	}

	private static <R> int readDistinct(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			Results<R> results) {
		final var distinctResults = new HashSet<Object>();
		final Consumer<R> addResult = results::add;
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			final boolean added = rowReader.readDistinctRow( rowProcessingState, distinctResults, addResult );
			rowProcessingState.finishRowProcessing( added );
			readRows++;
		}
		return readRows;
	}

	private static <R> int readUniqueAssert(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			Results<R> results) {
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			if ( !results.addUnique( rowReader.readRow( rowProcessingState ) ) ) {
				throw new HibernateException(
						String.format(
								Locale.ROOT,
								"Duplicate row was found and `%s` was specified",
								UniqueSemantic.ASSERT
						)
				);
			}
			rowProcessingState.finishRowProcessing( true );
			readRows++;
		}
		return readRows;
	}

	private static <R> int readUnique(
			RowProcessingState rowProcessingState,
			RowReader<R> rowReader,
			Results<R> results) {
		int readRows = 0;
		while ( rowProcessingState.next() ) {
			final boolean added = results.addUnique( rowReader.readRow( rowProcessingState ) );
			rowProcessingState.finishRowProcessing( added );
			readRows++;
		}
		return readRows;
	}

	@SuppressWarnings("unchecked") //TODO: fix the unchecked casts
	private JavaType<R> resolveDomainResultJavaType(
			Class<R> domainResultResultJavaType,
			List<JavaType<?>> resultJavaTypes,
			TypeConfiguration typeConfiguration) {
		final var javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();

		if ( domainResultResultJavaType != null ) {
			final var resultJavaType = javaTypeRegistry.resolveDescriptor( domainResultResultJavaType );
			// Could be that the user requested a more general type than the actual type,
			// so resolve the most concrete type since this type is used to determine equality of objects
			if ( resultJavaTypes.size() == 1
					&& isMoreConcrete( resultJavaType, resultJavaTypes.get( 0 ) ) ) {
				return (JavaType<R>) resultJavaTypes.get( 0 );
			}
			return resultJavaType;
		}

		if ( resultJavaTypes.size() == 1 ) {
			final var firstJavaType = resultJavaTypes.get( 0 );
			return firstJavaType == null
					? (JavaType<R>) javaTypeRegistry.resolveDescriptor( Object.class )
					: (JavaType<R>) firstJavaType;
		}
		else {
			return (JavaType<R>) javaTypeRegistry.resolveDescriptor( Object[].class );
		}
	}

	private static boolean isMoreConcrete(JavaType<?> resultJavaType, @Nullable JavaType<?> javaType) {
		return javaType != null
			&& resultJavaType.getJavaTypeClass().isAssignableFrom( javaType.getJavaTypeClass() );
	}

	@Override
	public boolean canResultsBeCached() {
		return true;
	}

	@Override
	public String toString() {
		return "ListResultsConsumer(" + uniqueSemantic + ")";
	}
}
