package org.hibernate.sql.results.graph.collection.internal;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.internal.InitializersList;
import org.hibernate.sql.results.internal.LoadingCollectionEntryImpl;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;
import org.hibernate.sql.results.internal.StandardRowReader;
import org.hibernate.sql.results.jdbc.internal.JsonArrayResultSet;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.format.JsonDocumentItemType;
import org.hibernate.type.format.JsonDocumentReader;
import org.hibernate.type.format.StringJsonDocumentReader;

import static org.hibernate.internal.log.LoggingHelper.toLoggableString;

/**
 * Initializes a collection fetched {@linkplain NestedCollectionFetch nested}
 * from the aggregated value in the row of the owner. The rows of the nested
 * collection are read just as the rows of the query of a collection loader are
 * read: the selections of the subquery extract their JDBC values from a
 * {@link JsonArrayResultSet}, and a {@link StandardRowReader} drives the element
 * initializers through a {@link NestedCollectionRowProcessingState}. Every element
 * is added to the loading collection.
 *
 * @author Khurelkhuyag
 *
 * @since 8.1
 */
public class NestedCollectionInitializer
		extends AbstractNonJoinCollectionInitializer<NestedCollectionInitializer.NestedCollectionInitializerData> {

	private final SqlSelection aggregateSelection;
	private final boolean counted;
	private final SqlSelection[] rowSelections;
	private final int[] rowColumnTypes;
	private final boolean javaTimeCalendar;
	private final DomainResultAssembler<?>[] elementAssemblers;
	private final Initializer<?>[] elementRootInitializers;
	private final InitializersList elementInitializers;
	private final int elementInitializerCount;
	private final CollectionClassification classification;
	private final int listIndexBase;

	public static class NestedCollectionInitializerData extends AbstractCollectionInitializer.CollectionInitializerData {
		private final NestedCollectionRowProcessingState elementRowProcessingState;
		private final StandardRowReader<Object[]> elementRowReader;

		public NestedCollectionInitializerData(
				RowProcessingState rowProcessingState,
				NestedCollectionInitializer initializer) {
			super( rowProcessingState );
			elementRowProcessingState =
					new NestedCollectionRowProcessingState( rowProcessingState, initializer.elementInitializerCount );
			elementRowReader = new StandardRowReader<>(
					initializer.elementAssemblers,
					initializer.elementRootInitializers,
					initializer.elementInitializers.getInitializers(),
					initializer.elementInitializers.getSortedForResolveInstance(),
					false,
					RowTransformerArrayImpl.instance(),
					Object[].class
			);
		}
	}

	public NestedCollectionInitializer(
			NavigablePath fetchedPath,
			PluralAttributeMapping fetchedMapping,
			InitializerParent<?> parent,
			@Nullable DomainResult<?> collectionKeyResult,
			SqlSelection aggregateSelection,
			boolean counted,
			List<SqlSelection> rowSelections,
			Fetch elementFetch,
			@Nullable Fetch indexFetch,
			FetchOptions fetchOptions,
			AssemblerCreationState creationState) {
		super( fetchedPath, fetchedMapping, parent, collectionKeyResult, false, fetchOptions, creationState );
		this.aggregateSelection = aggregateSelection;
		this.counted = counted;
		this.rowSelections = rowSelections.toArray( new SqlSelection[0] );
		this.rowColumnTypes = columnTypes( rowSelections );
		this.javaTimeCalendar =
				creationState.getSqlAstCreationContext().getDialect().convertsJdbcTemporalsUsingJavaTime();
		this.classification = fetchedMapping.getMappedType().getCollectionSemantics().getCollectionClassification();
		final var indexMetadata = fetchedMapping.getIndexMetadata();
		this.listIndexBase = indexMetadata == null ? 0 : indexMetadata.getListIndexBase();

		final var elementCreationState = new NestedCollectionAssemblerCreationState( creationState );
		final var elementAssembler = elementFetch.createAssembler( this, elementCreationState );
		this.elementAssemblers = indexFetch == null
				? new DomainResultAssembler<?>[] { elementAssembler }
				: new DomainResultAssembler<?>[] { elementAssembler, indexFetch.createAssembler( this, elementCreationState ) };
		this.elementInitializers = elementCreationState.buildInitializersList();
		this.elementInitializerCount = elementCreationState.getInitializerCount();
		final List<Initializer<?>> roots = new ArrayList<>();
		for ( var initializer : elementInitializers.getInitializers() ) {
			if ( initializer.getParent() == this ) {
				roots.add( initializer );
			}
		}
		this.elementRootInitializers = roots.toArray( Initializer.EMPTY_ARRAY );
	}

	/**
	 * The JDBC type of each column of a row, that is, of each selection which isn't virtual.
	 */
	private static int[] columnTypes(List<SqlSelection> rowSelections) {
		int columnCount = 0;
		for ( var selection : rowSelections ) {
			columnCount = Math.max( columnCount, selection.getJdbcResultSetIndex() );
		}
		final int[] columnTypes = new int[columnCount];
		for ( var selection : rowSelections ) {
			if ( !selection.isVirtual() ) {
				columnTypes[selection.getJdbcResultSetIndex() - 1] =
						selection.getExpressionType().getSingleJdbcMapping().getJdbcType().getJdbcTypeCode();
			}
		}
		return columnTypes;
	}

	@Override
	protected NestedCollectionInitializerData createInitializerData(RowProcessingState rowProcessingState) {
		return new NestedCollectionInitializerData( rowProcessingState, this );
	}

	@Override
	public void startLoading(RowProcessingState rowProcessingState) {
		super.startLoading( rowProcessingState );
		final var data = getData( rowProcessingState );
		data.elementRowReader.startLoading( data.elementRowProcessingState );
	}

	@Override
	protected boolean readsCollectionFromRow() {
		return true;
	}

	@Override
	public void resolveInstance(NestedCollectionInitializerData data) {
		resolveInstance( data, false );
		final var collection = data.getCollectionInstance();
		if ( collection != null && !collection.wasInitialized() ) {
			final var collectionKey = data.collectionKey;
			assert collectionKey != null;
			readCollection( data, collection, collectionKey );
		}
	}

	@Override
	public void resolveInstance(@Nullable Object instance, NestedCollectionInitializerData data) {
		resolveInstance( instance, data, false );
		readUninitializedCollection( data );
	}

	@Override
	public void initializeInstanceFromParent(Object parentInstance, NestedCollectionInitializerData data) {
		final Object instance = getInitializedPart().getValue( parentInstance );
		if ( instance == null ) {
			setMissing( data );
		}
		else {
			data.setCollectionInstance( getCollection( data, instance ) );
			data.setState( State.INITIALIZED );
			readUninitializedCollection( data );
		}
	}

	/**
	 * Reads the aggregated value into a collection which is already
	 * managed, but not initialized, instead of loading it separately.
	 */
	private void readUninitializedCollection(NestedCollectionInitializerData data) {
		final var collection = data.getCollectionInstance();
		if ( collection != null && !collection.wasInitialized() ) {
			readCollection(
					data,
					collection,
					new CollectionKey( getCollectionAttributeMapping().getCollectionDescriptor(), collection.getKey() )
			);
		}
	}

	@Override
	public void resolveState(NestedCollectionInitializerData data) {
		super.resolveState( data );
		// the collection is not initialized from this row, but the aggregate must still be put in the query cache
		data.getRowProcessingState().getJdbcValue( aggregateSelection );
	}

	private void readCollection(
			NestedCollectionInitializerData data,
			PersistentCollection<?> collection,
			CollectionKey collectionKey) {
		final var rowProcessingState = data.getRowProcessingState();
		final var loadContexts = rowProcessingState.getSession().getPersistenceContextInternal().getLoadContexts();
		if ( loadContexts.findLoadingCollectionEntry( collectionKey ) == null ) {
			final var loadingEntry = new LoadingCollectionEntryImpl(
					getCollectionAttributeMapping().getCollectionDescriptor(),
					this,
					collectionKey.getKey(),
					collection
			);
			rowProcessingState.getJdbcValuesSourceProcessingState()
					.registerLoadingCollection( collectionKey, loadingEntry );
			final Object json = rowProcessingState.getJdbcValue( aggregateSelection );
			if ( json != null ) {
				readRows( (String) json, data, loadingEntry );
			}
		}
	}

	/**
	 * Reads {@code [[1,"a",null],[2,"b",3]]}, or {@code [2,[[1,"a",null],[2,"b",3]]]} when the
	 * number of rows is aggregated too. The JDBC values of a row are extracted by the selections
	 * of the subquery, just as the values of a row of a result set are, and its element is added
	 * to the loading collection.
	 */
	private void readRows(String json, NestedCollectionInitializerData data, LoadingCollectionEntryImpl loadingEntry) {
		final var session = data.getRowProcessingState().getSession();
		final var elementRowProcessingState = data.elementRowProcessingState;
		final var reader = new StringJsonDocumentReader( json );
		try {
			final int count;
			if ( counted ) {
				expect( reader, JsonDocumentItemType.ARRAY_START );
				expect( reader, JsonDocumentItemType.NUMERIC_VALUE );
				count = reader.getIntegerValue();
			}
			else {
				count = -1;
			}
			final var rows = new JsonArrayResultSet( reader, rowColumnTypes, javaTimeCalendar );
			int read = 0;
			while ( rows.next() ) {
				final var row = new Object[rowSelections.length];
				for ( var selection : rowSelections ) {
					row[selection.getValuesArrayPosition()] =
							selection.getJdbcValueExtractor()
									.extract( rows, selection.getJdbcResultSetIndex(), session );
				}
				elementRowProcessingState.setCurrentRow( row );
				addElement( data.elementRowReader.readRow( elementRowProcessingState ), loadingEntry );
				read++;
			}
			elementRowProcessingState.setCurrentRow( null );
			if ( counted ) {
				if ( read != count ) {
					throw new HibernateException(
							"Nested collection '" + getCollectionAttributeMapping().getNavigableRole().getFullPath()
									+ "' was truncated, " + read + " of " + count
									+ " rows were read, group_concat_max_len must be increased"
					);
				}
				expect( reader, JsonDocumentItemType.ARRAY_END );
			}
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert(
					e,
					"Could not extract nested collection '"
							+ getCollectionAttributeMapping().getNavigableRole().getFullPath() + "'"
			);
		}
	}

	private void addElement(Object[] elementAndIndex, LoadingCollectionEntryImpl loadingEntry) {
		final Object element = elementAndIndex[0];
		if ( element != null ) {
			loadingEntry.load( loadingState -> {
				if ( classification == CollectionClassification.LIST ) {
					final int position = (Integer) elementAndIndex[1] - listIndexBase;
					for ( int i = loadingState.size(); i <= position; i++ ) {
						loadingState.add( null );
					}
					loadingState.set( position, element );
				}
				else {
					loadingState.add( element );
				}
			} );
		}
	}

	@Override
	public void endLoading(NestedCollectionInitializerData data) {
		super.endLoading( data );
		data.elementRowReader.finishUp( data.elementRowProcessingState );
	}

	private static void expect(JsonDocumentReader reader, JsonDocumentItemType expected) throws SQLException {
		if ( !reader.hasNext() || reader.next() != expected ) {
			// the JSON itself is not part of the message, since it contains the values of every element
			throw new SQLException( "Malformed nested collection, expected " + expected );
		}
	}

	@Override
	public String toString() {
		return "NestedCollectionInitializer(" + toLoggableString( getNavigablePath() ) + ")";
	}
}
