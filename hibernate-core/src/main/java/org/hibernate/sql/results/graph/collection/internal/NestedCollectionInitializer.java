package org.hibernate.sql.results.graph.collection.internal;

import java.sql.Date;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.JdbcMapping;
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
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.format.JsonDocumentItemType;
import org.hibernate.type.format.JsonDocumentReader;
import org.hibernate.type.format.JsonValueJDBCTypeAdapter;
import org.hibernate.type.format.JsonValueJDBCTypeAdapterFactory;
import org.hibernate.type.format.StringJsonDocumentReader;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.internal.log.LoggingHelper.toLoggableString;

/**
 * Initializes a collection fetched {@linkplain NestedCollectionFetch nested}
 * from the aggregated value in the row of the owner. The rows of the nested
 * collection are read by a {@link StandardRowReader} of their own, driving the
 * element initializers through a {@link NestedCollectionRowProcessingState}, just as
 * the rows of the query of a collection loader are read, and every element is added to
 * the loading collection.
 *
 * @author Khurelkhuyag
 *
 * @since 8.1
 */
public class NestedCollectionInitializer
		extends AbstractNonJoinCollectionInitializer<NestedCollectionInitializer.NestedCollectionInitializerData> {

	private final SqlSelection aggregateSelection;
	private final boolean counted;
	private final int rowLength;
	/**
	 * For every value of a nested row, in the order of the JSON array, the positions in
	 * the values array it is read into: more than one for a virtual selection
	 */
	private final int[][] valuesArrayPositions;
	private final JdbcMapping[] jdbcMappings;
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
		this.rowLength = rowSelections.size();
		this.jdbcMappings = new JdbcMapping[rowLength];
		final List<List<Integer>> positions = new ArrayList<>();
		for ( var selection : rowSelections ) {
			final int valuesArrayPosition = selection.getValuesArrayPosition();
			jdbcMappings[valuesArrayPosition] = selection.getExpressionType().getSingleJdbcMapping();
			// the JDBC position is the position in the JSON array, and is shared by virtual selections
			final int jsonPosition = selection.getJdbcResultSetIndex() - 1;
			while ( positions.size() <= jsonPosition ) {
				positions.add( new ArrayList<>( 1 ) );
			}
			positions.get( jsonPosition ).add( valuesArrayPosition );
		}
		this.valuesArrayPositions = new int[positions.size()][];
		for ( int i = 0; i < valuesArrayPositions.length; i++ ) {
			valuesArrayPositions[i] = positions.get( i ).stream().mapToInt( Integer::intValue ).toArray();
		}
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
	 * Can every value read by the given selections be decoded from the JSON representation
	 * of the column, and with the semantics of the JDBC extraction of its type?
	 */
	static boolean isDecodable(List<SqlSelection> selections, TypeConfiguration typeConfiguration) {
		final var jdbcTypeRegistry = typeConfiguration.getJdbcTypeRegistry();
		for ( var selection : selections ) {
			final var expressionType = selection.getExpressionType();
			if ( expressionType == null || expressionType.getJdbcTypeCount() != 1 ) {
				return false;
			}
			final var jdbcMapping = expressionType.getSingleJdbcMapping();
			final var jdbcType = jdbcMapping.getJdbcType();
			final int sqlTypeCode = jdbcType.getDefaultSqlTypeCode();
			if ( !isSupportedType( sqlTypeCode )
					// a custom JdbcType, for example, of a UserType, has its own extraction
					|| jdbcTypeRegistry.getDescriptor( sqlTypeCode ).getClass() != jdbcType.getClass()
					// a value read as an Object, for example, a row id, has no type to decode to
					|| jdbcMapping.getJdbcJavaType().getJavaTypeClass() == Object.class ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The types of which every dialect renders and reads a JSON representation.
	 */
	private static boolean isSupportedType(int sqlTypeCode) {
		return switch ( sqlTypeCode ) {
			case SqlTypes.BIT, SqlTypes.BOOLEAN,
					SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT,
					SqlTypes.REAL, SqlTypes.FLOAT, SqlTypes.DOUBLE, SqlTypes.NUMERIC, SqlTypes.DECIMAL,
					SqlTypes.CHAR, SqlTypes.NCHAR, SqlTypes.VARCHAR, SqlTypes.NVARCHAR, SqlTypes.ENUM,
					SqlTypes.LONGVARCHAR, SqlTypes.LONGNVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONG32NVARCHAR,
					SqlTypes.DATE, SqlTypes.TIME, SqlTypes.TIMESTAMP,
					SqlTypes.LOCAL_DATE, SqlTypes.LOCAL_TIME, SqlTypes.LOCAL_DATE_TIME -> true;
			default -> false;
		};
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
				final var elementRowProcessingState = data.elementRowProcessingState;
				for ( var row : readRows( (String) json, rowProcessingState.getSession() ) ) {
					elementRowProcessingState.setCurrentRow( row );
					addElement( data.elementRowReader.readRow( elementRowProcessingState ), loadingEntry );
				}
				elementRowProcessingState.setCurrentRow( null );
			}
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

	/**
	 * Reads {@code [[1,"a",null],[2,"b",3]]}, or {@code [2,[[1,"a",null],[2,"b",3]]]} when
	 * the number of rows is aggregated too, into rows of JDBC values.
	 */
	private List<Object[]> readRows(String json, WrapperOptions options) {
		final var reader = new StringJsonDocumentReader( json );
		final var adapter = JsonValueJDBCTypeAdapterFactory.getAdapter( reader, false );
		final List<Object[]> rows = new ArrayList<>();
		try {
			expect( reader, JsonDocumentItemType.ARRAY_START, "an array" );
			final int count;
			if ( counted ) {
				expect( reader, JsonDocumentItemType.NUMERIC_VALUE, "the number of rows" );
				count = reader.getIntegerValue();
				expect( reader, JsonDocumentItemType.ARRAY_START, "an array" );
			}
			else {
				count = -1;
			}
			while ( reader.hasNext() ) {
				final var item = reader.next();
				if ( item == JsonDocumentItemType.ARRAY_END ) {
					if ( counted ) {
						if ( rows.size() != count ) {
							throw new HibernateException(
									"Nested collection '" + getCollectionAttributeMapping().getNavigableRole().getFullPath()
											+ "' was truncated, " + rows.size() + " of " + count
											+ " rows were read, group_concat_max_len must be increased"
							);
						}
						expect( reader, JsonDocumentItemType.ARRAY_END, "the end of the array" );
					}
					return rows;
				}
				else if ( item == JsonDocumentItemType.ARRAY_START ) {
					rows.add( readRow( reader, adapter, options ) );
				}
				else {
					throw malformed( "an array for row " + rows.size() );
				}
			}
			throw malformed( "the end of the array" );
		}
		catch (SQLException e) {
			throw new HibernateException( "Could not read nested collection '"
					+ getCollectionAttributeMapping().getNavigableRole().getFullPath() + "'", e );
		}
	}

	private Object[] readRow(JsonDocumentReader reader, JsonValueJDBCTypeAdapter adapter, WrapperOptions options)
			throws SQLException {
		final var row = new Object[rowLength];
		for ( int[] positions : valuesArrayPositions ) {
			final var item = reader.next();
			for ( int position : positions ) {
				row[position] = readValue( item, reader, adapter, jdbcMappings[position], options );
			}
		}
		if ( reader.next() != JsonDocumentItemType.ARRAY_END ) {
			throw malformed( "the end of a row of " + valuesArrayPositions.length + " values" );
		}
		return row;
	}

	private Object readValue(
			JsonDocumentItemType item,
			JsonDocumentReader reader,
			JsonValueJDBCTypeAdapter adapter,
			JdbcMapping jdbcMapping,
			WrapperOptions options)
			throws SQLException {
		final var javaType = jdbcMapping.getJdbcJavaType();
		final var jdbcType = jdbcMapping.getJdbcType();
		return switch ( item ) {
			case NULL_VALUE -> null;
			case BOOLEAN_VALUE -> javaType.wrap( reader.getBooleanValue(), options );
			case NUMERIC_VALUE -> adapter.fromNumericValue( javaType, jdbcType, reader, options );
			case VALUE -> switch ( jdbcType.getDefaultSqlTypeCode() ) {
				// the database renders the local date or time, which
				// is read just as the JDBC driver would read the column
				case SqlTypes.TIMESTAMP -> javaType.wrap( timestamp( reader.getStringValue(), options ), options );
				case SqlTypes.TIME -> javaType.wrap( time( reader.getStringValue(), options ), options );
				case SqlTypes.DATE -> javaType.wrap( date( reader.getStringValue(), options ), options );
				default -> adapter.fromValue( javaType, jdbcType, reader, options );
			};
			default -> throw malformed( "a value" );
		};
	}

	/**
	 * Reads a local date and time as {@link java.sql.ResultSet#getTimestamp(int)} does, or, given a
	 * {@linkplain org.hibernate.cfg.JdbcSettings#JDBC_TIME_ZONE JDBC time zone}, as
	 * {@link java.sql.ResultSet#getTimestamp(int, java.util.Calendar)} does.
	 */
	private static Timestamp timestamp(String value, WrapperOptions options) {
		// some databases render a space instead of the T
		final var localDateTime = LocalDateTime.parse( value.replace( ' ', 'T' ) );
		final var timeZone = options.getJdbcTimeZone();
		return timeZone == null
				? Timestamp.valueOf( localDateTime )
				: Timestamp.from( localDateTime.atZone( timeZone.toZoneId() ).toInstant() );
	}

	/**
	 * Reads a local time, keeping its milliseconds, as {@link java.sql.ResultSet#getTime} does.
	 */
	private static Time time(String value, WrapperOptions options) {
		final var timeZone = options.getJdbcTimeZone();
		final var zone = timeZone == null ? ZoneId.systemDefault() : timeZone.toZoneId();
		return new Time( LocalTime.parse( value ).atDate( LocalDate.EPOCH ).atZone( zone ).toInstant().toEpochMilli() );
	}

	/**
	 * Reads a local date as {@link java.sql.ResultSet#getDate} does.
	 */
	private static Date date(String value, WrapperOptions options) {
		final var localDate = LocalDate.parse( value );
		final var timeZone = options.getJdbcTimeZone();
		return timeZone == null
				? Date.valueOf( localDate )
				: new Date( localDate.atStartOfDay( timeZone.toZoneId() ).toInstant().toEpochMilli() );
	}

	private static void expect(JsonDocumentReader reader, JsonDocumentItemType expected, String description) {
		if ( !reader.hasNext() || reader.next() != expected ) {
			throw malformed( description );
		}
	}

	/**
	 * The JSON itself is not part of the message, since it contains the values of every element.
	 */
	private static HibernateException malformed(String expected) {
		return new HibernateException( "Malformed nested collection, expected " + expected );
	}

	@Override
	public String toString() {
		return "NestedCollectionInitializer(" + toLoggableString( getNavigablePath() ) + ")";
	}
}
