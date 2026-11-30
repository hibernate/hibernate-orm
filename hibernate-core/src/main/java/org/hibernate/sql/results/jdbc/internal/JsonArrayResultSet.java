package org.hibernate.sql.results.jdbc.internal;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URL;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.RowId;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Map;
import java.util.TimeZone;

import jakarta.annotation.Nullable;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;
import org.hibernate.type.format.JsonDocumentItemType;
import org.hibernate.type.format.JsonDocumentReader;

import static org.hibernate.type.SqlTypes.isFloatOrRealOrDouble;
import static org.hibernate.type.SqlTypes.isIntegral;
import static org.hibernate.type.SqlTypes.isNumericOrDecimal;

/**
 * A read-only, forward-only {@link ResultSet} over a JSON array of rows, each an array of
 * the values of its columns as rendered by the database, for example, the result
 * {@code [[1,"a",null],[2,"b",true]]} of {@code json_arrayagg(json_array(id, name, active))}.
 * <p>
 * This allows the {@link org.hibernate.type.descriptor.ValueExtractor} of a selection to
 * extract a value from a row nested in a JSON document, just as it extracts a value from
 * a row of a JDBC result set, so that the {@link org.hibernate.type.descriptor.jdbc.JdbcType}
 * of the selection decides how the value is read.
 * <p>
 * This class plays the role of the JDBC driver, but its contract is deliberately limited to
 * access by column index, using a getter for which JDBC drivers agree on the result, given
 * the SQL type of the column:
 * <table>
 * <tr><th>SQL type of the column</th><th>Getters</th></tr>
 * <tr><td>{@code BOOLEAN}, {@code BIT}</td>
 *     <td>{@code getBoolean()}, and the getters of integers, which return 1 or 0</td></tr>
 * <tr><td>{@code TINYINT}, {@code SMALLINT}, {@code INTEGER}, {@code BIGINT}</td>
 *     <td>the getters of integers, {@code getBigDecimal()}, {@code getFloat()}, {@code getDouble()},
 *     {@code getString()}, and {@code getBoolean()} of 1 or 0</td></tr>
 * <tr><td>{@code NUMERIC}, {@code DECIMAL}</td>
 *     <td>{@code getBigDecimal()}, {@code getFloat()}, {@code getDouble()}, and the getters of
 *     integers</td></tr>
 * <tr><td>{@code REAL}, {@code FLOAT}</td><td>{@code getFloat()}</td></tr>
 * <tr><td>{@code DOUBLE}</td><td>{@code getDouble()}</td></tr>
 * <tr><td>{@code CHAR}, {@code VARCHAR}, and so on</td><td>{@code getString()}, {@code getNString()}</td></tr>
 * <tr><td>{@code DATE}</td><td>{@code getDate()}, {@code getTimestamp()}</td></tr>
 * <tr><td>{@code TIME}</td><td>{@code getTime()}</td></tr>
 * <tr><td>{@code TIMESTAMP}</td><td>{@code getTimestamp()}, {@code getTime()}</td></tr>
 * </table>
 * A getter of integers returns a value only if it is an integer in the range of the type it
 * returns, since drivers disagree on how a fraction is rounded. {@code getObject(int)} returns
 * the object JDBC specifies for the SQL type of the column, except for a {@code TINYINT},
 * {@code SMALLINT}, {@code DATE}, or {@code TIMESTAMP}, for which drivers return objects of
 * different classes, and {@code getObject(int, Class)} returns what the getter of the given
 * class returns, or a {@link LocalDate}, {@link LocalTime}, or {@link LocalDateTime}.
 * <p>
 * A date, time, or timestamp is the local date or time held by the column, and is interpreted
 * in the default time zone, or in the time zone of a given {@link Calendar}. A {@link Date} or
 * {@link Timestamp} is returned only if the calendar of {@code java.sql} and {@code java.time}
 * read it as the same date and time, since a driver uses one or the other: not for a date
 * before 1582, nor before the time zone adopted a standard time, which is before 1900.
 * <p>
 * Any other access is refused with a {@link SQLFeatureNotSupportedException}, and any other
 * value with a {@link SQLDataException}, instead of returning a value a JDBC driver might not
 * have returned.
 *
 * @since 8.1
 */
public class JsonArrayResultSet implements ResultSet {
	/**
	 * A date, a time, or both, separated by a T or a space. A getter reads the part
	 * it returns, since the type of a column might have a time, for example, where a
	 * getter returns a date.
	 */
	private static final DateTimeFormatter DATE_AND_TIME = new DateTimeFormatterBuilder()
			.optionalStart().append( DateTimeFormatter.ISO_LOCAL_DATE ).optionalEnd()
			.optionalStart().appendLiteral( 'T' ).optionalEnd()
			.optionalStart().appendLiteral( ' ' ).optionalEnd()
			.optionalStart().append( DateTimeFormatter.ISO_LOCAL_TIME ).optionalEnd()
			.toFormatter();

	private final JsonDocumentReader reader;
	private final int[] columnTypes;
	// each a String, a Boolean, a JsonNumber, or null
	private final Object[] row;
	private int rowNumber;
	private boolean onRow;
	private boolean wasNull;

	/**
	 * @param reader a reader positioned at the start of the array of rows
	 * @param columnTypes the {@linkplain org.hibernate.type.descriptor.jdbc.JdbcType#getJdbcTypeCode()
	 *                    JDBC type} of each column
	 */
	public JsonArrayResultSet(JsonDocumentReader reader, int[] columnTypes) throws SQLException {
		this.reader = reader;
		this.columnTypes = new int[columnTypes.length];
		for ( int i = 0; i < columnTypes.length; i++ ) {
			this.columnTypes[i] = standardType( columnTypes[i] );
		}
		this.row = new Object[columnTypes.length];
		if ( nextItem() != JsonDocumentItemType.ARRAY_START ) {
			throw malformed( "an array of rows" );
		}
	}

	/**
	 * Is a value of the given SQL type rendered in a JSON document by every dialect,
	 * such that it can be read back using the JDBC getter for the type?
	 */
	public static boolean supportsSqlType(int sqlTypeCode) {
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

	/**
	 * The type of {@link java.sql.Types} which a column of the given JDBC type has
	 * for a JDBC driver, where the type code is specific to Hibernate.
	 */
	private static int standardType(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.LOCAL_DATE -> SqlTypes.DATE;
			case SqlTypes.LOCAL_TIME -> SqlTypes.TIME;
			case SqlTypes.LOCAL_DATE_TIME -> SqlTypes.TIMESTAMP;
			case SqlTypes.LONG32VARCHAR -> SqlTypes.LONGVARCHAR;
			case SqlTypes.LONG32NVARCHAR -> SqlTypes.LONGNVARCHAR;
			case SqlTypes.ENUM -> SqlTypes.VARCHAR;
			default -> jdbcTypeCode;
		};
	}

	/**
	 * The text of a JSON number, which the getter reading it parses as the type it
	 * returns. A {@link BigDecimal} has no negative zero, for example.
	 */
	private record JsonNumber(String text) {
	}

	private static boolean isBoolean(int type) {
		return type == SqlTypes.BOOLEAN || type == SqlTypes.BIT;
	}

	private static boolean isCharacter(int type) {
		return SqlTypes.isCharacterType( type );
	}

	private JsonDocumentItemType nextItem() throws SQLException {
		try {
			if ( reader.hasNext() ) {
				return reader.next();
			}
		}
		catch (RuntimeException e) {
			throw malformed( e );
		}
		throw malformed( "the end of the array of rows" );
	}

	private SQLException malformed(String expected) {
		// the document is not part of the message, since it holds the values of every row
		return new SQLException( "Malformed JSON array of rows, expected " + expected + " after row " + rowNumber );
	}

	/**
	 * The reader reports a document it can't read, for example, a truncated one, by an unchecked
	 * exception, which is not the cause, since its message might hold a value of the document.
	 */
	private SQLException malformed(RuntimeException readerException) {
		return malformed( "well-formed JSON (" + readerException.getClass().getSimpleName() + ")" );
	}

	@Override
	public boolean next() throws SQLException {
		onRow = false;
		final var start = nextItem();
		if ( start == JsonDocumentItemType.ARRAY_END ) {
			return false;
		}
		else if ( start != JsonDocumentItemType.ARRAY_START ) {
			throw malformed( "a row" );
		}
		int column = 0;
		while ( true ) {
			final var item = nextItem();
			if ( item == JsonDocumentItemType.ARRAY_END ) {
				if ( column != row.length ) {
					throw malformed( "a row of " + row.length + " columns" );
				}
				rowNumber++;
				onRow = true;
				return true;
			}
			final Object value;
			try {
				value = switch ( item ) {
					case NULL_VALUE -> null;
					case BOOLEAN_VALUE -> reader.getBooleanValue();
					case NUMERIC_VALUE -> new JsonNumber( reader.getStringValue() );
					case VALUE -> reader.getStringValue();
					default -> throw malformed( "a column value" );
				};
			}
			catch (RuntimeException e) {
				throw malformed( e );
			}
			if ( column == row.length ) {
				throw malformed( "a row of " + row.length + " columns" );
			}
			row[column++] = value;
		}
	}

	private @Nullable Object value(int columnIndex) throws SQLException {
		if ( !onRow ) {
			throw new SQLException( "No current row" );
		}
		else if ( columnIndex < 1 || columnIndex > row.length ) {
			throw new SQLException( "Column " + columnIndex + " is not one of the " + row.length + " columns of the row" );
		}
		final Object value = row[columnIndex - 1];
		wasNull = value == null;
		return value;
	}

	private int type(int columnIndex) {
		return columnTypes[columnIndex - 1];
	}

	private SQLException unsupported(String getter, int columnIndex) {
		return new SQLFeatureNotSupportedException( getter + "() is not supported for column " + columnIndex
				+ " of type " + JdbcTypeNameMapper.getTypeName( type( columnIndex ) )
				+ " by a result set of JSON rows" );
	}

	private static BigDecimal decimal(JsonNumber number, int columnIndex) throws SQLException {
		try {
			return new BigDecimal( number.text() );
		}
		catch (NumberFormatException e) {
			throw invalid( "a number", columnIndex );
		}
	}

	private static SQLException invalid(String type, int columnIndex) {
		// the value is not part of the message
		return new SQLDataException( "The value of column " + columnIndex + " is not " + type );
	}

	private <T> @Nullable T nullable(T value) {
		return wasNull ? null : value;
	}

	@Override
	public boolean wasNull() {
		return wasNull;
	}

	// ~~~ strings

	@Override
	public String getString(int columnIndex) throws SQLException {
		final Object value = value( columnIndex );
		final int type = type( columnIndex );
		if ( !isCharacter( type ) && !isIntegral( type ) ) {
			throw unsupported( "getString", columnIndex );
		}
		else if ( value == null ) {
			return null;
		}
		else if ( value instanceof String string && isCharacter( type ) ) {
			return string;
		}
		else if ( value instanceof JsonNumber number && isIntegral( type ) ) {
			return decimal( number, columnIndex ).toPlainString();
		}
		else {
			throw invalid( isCharacter( type ) ? "a string" : "a number", columnIndex );
		}
	}

	@Override
	public String getNString(int columnIndex) throws SQLException {
		return getString( columnIndex );
	}

	// ~~~ booleans and numbers

	@Override
	public boolean getBoolean(int columnIndex) throws SQLException {
		final Object value = value( columnIndex );
		final int type = type( columnIndex );
		if ( !isBoolean( type ) && !isIntegral( type ) ) {
			throw unsupported( "getBoolean", columnIndex );
		}
		else if ( value == null ) {
			return false;
		}
		else if ( value instanceof Boolean bool ) {
			return bool;
		}
		else if ( value instanceof JsonNumber number && decimal( number, columnIndex ).signum() == 0 ) {
			return false;
		}
		else if ( value instanceof JsonNumber number && decimal( number, columnIndex ).compareTo( BigDecimal.ONE ) == 0 ) {
			return true;
		}
		else {
			throw invalid( "a boolean", columnIndex );
		}
	}

	/**
	 * An integer of any range, or null. A fraction is not rounded.
	 */
	private @Nullable BigDecimal integer(String getter, int columnIndex) throws SQLException {
		final Object value = value( columnIndex );
		final int type = type( columnIndex );
		if ( !isBoolean( type ) && !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( value == null ) {
			return null;
		}
		else if ( value instanceof Boolean bool ) {
			return bool ? BigDecimal.ONE : BigDecimal.ZERO;
		}
		else if ( value instanceof JsonNumber number ) {
			return decimal( number, columnIndex );
		}
		else {
			throw invalid( "a number", columnIndex );
		}
	}

	@Override
	public byte getByte(int columnIndex) throws SQLException {
		final var integer = integer( "getByte", columnIndex );
		try {
			return integer == null ? 0 : integer.byteValueExact();
		}
		catch (ArithmeticException e) {
			throw invalid( "a byte", columnIndex );
		}
	}

	@Override
	public short getShort(int columnIndex) throws SQLException {
		final var integer = integer( "getShort", columnIndex );
		try {
			return integer == null ? 0 : integer.shortValueExact();
		}
		catch (ArithmeticException e) {
			throw invalid( "a short", columnIndex );
		}
	}

	@Override
	public int getInt(int columnIndex) throws SQLException {
		final var integer = integer( "getInt", columnIndex );
		try {
			return integer == null ? 0 : integer.intValueExact();
		}
		catch (ArithmeticException e) {
			throw invalid( "an int", columnIndex );
		}
	}

	@Override
	public long getLong(int columnIndex) throws SQLException {
		final var integer = integer( "getLong", columnIndex );
		try {
			return integer == null ? 0 : integer.longValueExact();
		}
		catch (ArithmeticException e) {
			throw invalid( "a long", columnIndex );
		}
	}

	@Override
	public BigDecimal getBigDecimal(int columnIndex) throws SQLException {
		final Object value = value( columnIndex );
		final int type = type( columnIndex );
		if ( !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( "getBigDecimal", columnIndex );
		}
		else if ( value == null ) {
			return null;
		}
		else if ( value instanceof JsonNumber number ) {
			return decimal( number, columnIndex );
		}
		else {
			throw invalid( "a number", columnIndex );
		}
	}

	/**
	 * The text of the number of the column, if it has the given floating point type, or an
	 * exact numeric type. A number which isn't finite is rendered as a string.
	 */
	private @Nullable String floatingPoint(String getter, int columnIndex, boolean ofType) throws SQLException {
		final Object value = value( columnIndex );
		final int type = type( columnIndex );
		if ( !ofType && !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( value == null ) {
			return null;
		}
		else if ( value instanceof JsonNumber number ) {
			return number.text();
		}
		else if ( value instanceof String string && isFloatOrRealOrDouble( type ) ) {
			return string;
		}
		else {
			throw invalid( "a number", columnIndex );
		}
	}

	@Override
	public float getFloat(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		final String number =
				floatingPoint( "getFloat", columnIndex, type == SqlTypes.REAL || type == SqlTypes.FLOAT );
		try {
			// keeps the sign of a zero
			return number == null ? 0 : Float.parseFloat( number );
		}
		catch (NumberFormatException e) {
			throw invalid( "a float", columnIndex );
		}
	}

	@Override
	public double getDouble(int columnIndex) throws SQLException {
		final String number = floatingPoint( "getDouble", columnIndex, type( columnIndex ) == SqlTypes.DOUBLE );
		try {
			return number == null ? 0 : Double.parseDouble( number );
		}
		catch (NumberFormatException e) {
			throw invalid( "a double", columnIndex );
		}
	}

	// ~~~ dates and times

	private @Nullable TemporalAccessor dateAndTime(String getter, int columnIndex, int type, int otherType)
			throws SQLException {
		final Object value = value( columnIndex );
		final int columnType = type( columnIndex );
		if ( columnType != type && columnType != otherType ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( value == null ) {
			return null;
		}
		try {
			return DATE_AND_TIME.parse( value.toString() );
		}
		catch (DateTimeParseException e) {
			throw invalid( "a date or time", columnIndex );
		}
	}

	private static LocalDate date(TemporalAccessor dateAndTime, int columnIndex) throws SQLException {
		final var date = dateAndTime.query( TemporalQueries.localDate() );
		if ( date == null ) {
			throw invalid( "a date", columnIndex );
		}
		return date;
	}

	private static LocalTime time(TemporalAccessor dateAndTime, int columnIndex) throws SQLException {
		final var time = dateAndTime.query( TemporalQueries.localTime() );
		if ( time == null ) {
			throw invalid( "a time", columnIndex );
		}
		return time;
	}

	private static LocalDateTime dateTime(TemporalAccessor dateAndTime, int columnIndex) throws SQLException {
		final var time = dateAndTime.query( TemporalQueries.localTime() );
		return LocalDateTime.of( date( dateAndTime, columnIndex ), time == null ? LocalTime.MIDNIGHT : time );
	}

	/**
	 * The instant, in milliseconds, of the given local date and time in the default time zone,
	 * or in the time zone of the given calendar, according to the calendar of {@code java.sql},
	 * which has Julian dates before 1582, and no local mean time.
	 * <p>
	 * A JDBC driver computes the instant this way, or using {@code java.time}. So drivers
	 * disagree on a date and time which {@code java.time} doesn't read back from this instant,
	 * and it is refused. In a gap or overlap of the time zone, the two read the same date and
	 * time. But for a time repeated in an overlap, this is the instant of the second, where
	 * a driver using {@code java.time} returns the first.
	 */
	private static long epochMillis(LocalDateTime dateTime, @Nullable Calendar calendar, int columnIndex)
			throws SQLException {
		final var timeZone = calendar == null ? TimeZone.getDefault() : calendar.getTimeZone();
		final var legacyCalendar = new GregorianCalendar( timeZone );
		legacyCalendar.clear();
		legacyCalendar.set(
				dateTime.getYear(),
				dateTime.getMonthValue() - 1,
				dateTime.getDayOfMonth(),
				dateTime.getHour(),
				dateTime.getMinute(),
				dateTime.getSecond()
		);
		final long millis = legacyCalendar.getTimeInMillis();
		final var zone = timeZone.toZoneId();
		final var readBack = Instant.ofEpochMilli( millis ).atZone( zone ).toLocalDateTime();
		if ( !readBack.equals( dateTime.withNano( 0 ).atZone( zone ).toLocalDateTime() ) ) {
			// the value is not part of the message
			throw new SQLDataException( "The value of column " + columnIndex
					+ " is a date on which JDBC drivers disagree, being before 1582,"
					+ " or before the time zone had a standard time" );
		}
		return millis;
	}

	private @Nullable LocalDate localDate(String getter, int columnIndex) throws SQLException {
		// not the date of a timestamp: a driver might keep its time in the date it returns
		final var dateAndTime = dateAndTime( getter, columnIndex, SqlTypes.DATE, SqlTypes.DATE );
		return dateAndTime == null ? null : date( dateAndTime, columnIndex );
	}

	private @Nullable LocalTime localTime(String getter, int columnIndex) throws SQLException {
		final var dateAndTime = dateAndTime( getter, columnIndex, SqlTypes.TIME, SqlTypes.TIMESTAMP );
		return dateAndTime == null ? null : time( dateAndTime, columnIndex );
	}

	private @Nullable LocalDateTime localDateTime(String getter, int columnIndex) throws SQLException {
		final var dateAndTime = dateAndTime( getter, columnIndex, SqlTypes.TIMESTAMP, SqlTypes.DATE );
		return dateAndTime == null ? null : dateTime( dateAndTime, columnIndex );
	}

	@Override
	public Date getDate(int columnIndex) throws SQLException {
		return getDate( columnIndex, null );
	}

	@Override
	public Date getDate(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		final var date = localDate( "getDate", columnIndex );
		return date == null ? null : new Date( epochMillis( date.atStartOfDay(), calendar, columnIndex ) );
	}

	@Override
	public Time getTime(int columnIndex) throws SQLException {
		return getTime( columnIndex, null );
	}

	@Override
	public Time getTime(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		final var time = localTime( "getTime", columnIndex );
		// unlike Time.valueOf(), this keeps the milliseconds
		return time == null ? null
				: new Time( epochMillis( time.atDate( LocalDate.EPOCH ), calendar, columnIndex )
						+ time.getNano() / 1_000_000 );
	}

	@Override
	public Timestamp getTimestamp(int columnIndex) throws SQLException {
		return getTimestamp( columnIndex, null );
	}

	@Override
	public Timestamp getTimestamp(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		final var dateTime = localDateTime( "getTimestamp", columnIndex );
		if ( dateTime == null ) {
			return null;
		}
		final var timestamp = new Timestamp( epochMillis( dateTime, calendar, columnIndex ) );
		timestamp.setNanos( dateTime.getNano() );
		return timestamp;
	}

	// ~~~ objects

	@Override
	public Object getObject(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( isCharacter( type ) ) {
			return getString( columnIndex );
		}
		return switch ( type ) {
			case SqlTypes.BIT, SqlTypes.BOOLEAN -> nullable( getBoolean( columnIndex ) );
			case SqlTypes.INTEGER -> nullable( getInt( columnIndex ) );
			case SqlTypes.BIGINT -> nullable( getLong( columnIndex ) );
			case SqlTypes.REAL, SqlTypes.FLOAT -> nullable( getFloat( columnIndex ) );
			case SqlTypes.DOUBLE -> nullable( getDouble( columnIndex ) );
			case SqlTypes.NUMERIC, SqlTypes.DECIMAL -> getBigDecimal( columnIndex );
			case SqlTypes.TIME -> getTime( columnIndex );
			// drivers disagree on the object: an Integer or a Short for a SMALLINT, for example,
			// a Date or a Timestamp for a DATE, and a Timestamp or a LocalDateTime for a TIMESTAMP
			default -> throw unsupported( "getObject", columnIndex );
		};
	}

	@Override
	public <T> T getObject(int columnIndex, Class<T> type) throws SQLException {
		final Object object;
		if ( type == String.class ) {
			object = getString( columnIndex );
		}
		else if ( type == Boolean.class ) {
			object = nullable( getBoolean( columnIndex ) );
		}
		else if ( type == Byte.class ) {
			object = nullable( getByte( columnIndex ) );
		}
		else if ( type == Short.class ) {
			object = nullable( getShort( columnIndex ) );
		}
		else if ( type == Integer.class ) {
			object = nullable( getInt( columnIndex ) );
		}
		else if ( type == Long.class ) {
			object = nullable( getLong( columnIndex ) );
		}
		else if ( type == Float.class ) {
			object = nullable( getFloat( columnIndex ) );
		}
		else if ( type == Double.class ) {
			object = nullable( getDouble( columnIndex ) );
		}
		else if ( type == BigDecimal.class ) {
			object = getBigDecimal( columnIndex );
		}
		else if ( type == Date.class ) {
			object = getDate( columnIndex );
		}
		else if ( type == Time.class ) {
			object = getTime( columnIndex );
		}
		else if ( type == Timestamp.class ) {
			object = getTimestamp( columnIndex );
		}
		else if ( type == LocalDate.class ) {
			object = localDate( "getObject", columnIndex );
		}
		else if ( type == LocalTime.class ) {
			object = localTime( "getObject", columnIndex );
		}
		else if ( type == LocalDateTime.class ) {
			object = localDateTime( "getObject", columnIndex );
		}
		else {
			throw unsupported( "getObject", columnIndex );
		}
		return type.cast( object );
	}

	// ~~~ the result set

	@Override
	public int getRow() {
		return onRow ? rowNumber : 0;
	}

	@Override
	public int getType() {
		return TYPE_FORWARD_ONLY;
	}

	@Override
	public int getConcurrency() {
		return CONCUR_READ_ONLY;
	}

	@Override
	public int getFetchDirection() {
		return FETCH_FORWARD;
	}

	@Override
	public SQLWarning getWarnings() {
		return null;
	}

	@Override
	public void clearWarnings() {
	}

	@Override
	public boolean isClosed() {
		return false;
	}

	@Override
	public void close() {
	}

	@Override
	public <T> T unwrap(Class<T> type) throws SQLException {
		if ( type.isInstance( this ) ) {
			return type.cast( this );
		}
		else {
			throw new SQLException( "Not a wrapper for " + type.getName() );
		}
	}

	@Override
	public boolean isWrapperFor(Class<?> type) {
		return type.isInstance( this );
	}

	// ~~~ everything else is unsupported

	private static SQLException unsupported() {
		return new SQLFeatureNotSupportedException( "Not supported by a result set of JSON rows" );
	}

	@Override public BigDecimal getBigDecimal(int columnIndex, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public byte[] getBytes(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public InputStream getAsciiStream(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public InputStream getUnicodeStream(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public InputStream getBinaryStream(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public String getString(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public boolean getBoolean(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public byte getByte(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public short getShort(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public int getInt(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public long getLong(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public float getFloat(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public double getDouble(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public BigDecimal getBigDecimal(String columnLabel, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public byte[] getBytes(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Date getDate(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Time getTime(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Timestamp getTimestamp(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public InputStream getAsciiStream(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public InputStream getUnicodeStream(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public InputStream getBinaryStream(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public String getCursorName() throws SQLException { throw unsupported(); }
	@Override public ResultSetMetaData getMetaData() throws SQLException { throw unsupported(); }
	@Override public Object getObject(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public int findColumn(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Reader getCharacterStream(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Reader getCharacterStream(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public BigDecimal getBigDecimal(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public boolean isBeforeFirst() throws SQLException { throw unsupported(); }
	@Override public boolean isAfterLast() throws SQLException { throw unsupported(); }
	@Override public boolean isFirst() throws SQLException { throw unsupported(); }
	@Override public boolean isLast() throws SQLException { throw unsupported(); }
	@Override public void beforeFirst() throws SQLException { throw unsupported(); }
	@Override public void afterLast() throws SQLException { throw unsupported(); }
	@Override public boolean first() throws SQLException { throw unsupported(); }
	@Override public boolean last() throws SQLException { throw unsupported(); }
	@Override public boolean absolute(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public boolean relative(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public boolean previous() throws SQLException { throw unsupported(); }
	@Override public void setFetchDirection(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public void setFetchSize(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public int getFetchSize() throws SQLException { throw unsupported(); }
	@Override public boolean rowUpdated() throws SQLException { throw unsupported(); }
	@Override public boolean rowInserted() throws SQLException { throw unsupported(); }
	@Override public boolean rowDeleted() throws SQLException { throw unsupported(); }
	@Override public void updateNull(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public void updateBoolean(int columnIndex, boolean value) throws SQLException { throw unsupported(); }
	@Override public void updateByte(int columnIndex, byte value) throws SQLException { throw unsupported(); }
	@Override public void updateShort(int columnIndex, short value) throws SQLException { throw unsupported(); }
	@Override public void updateInt(int columnIndex, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateLong(int columnIndex, long length) throws SQLException { throw unsupported(); }
	@Override public void updateFloat(int columnIndex, float value) throws SQLException { throw unsupported(); }
	@Override public void updateDouble(int columnIndex, double value) throws SQLException { throw unsupported(); }
	@Override public void updateBigDecimal(int columnIndex, BigDecimal value) throws SQLException { throw unsupported(); }
	@Override public void updateString(int columnIndex, String value) throws SQLException { throw unsupported(); }
	@Override public void updateBytes(int columnIndex, byte[] value) throws SQLException { throw unsupported(); }
	@Override public void updateDate(int columnIndex, Date value) throws SQLException { throw unsupported(); }
	@Override public void updateTime(int columnIndex, Time value) throws SQLException { throw unsupported(); }
	@Override public void updateTimestamp(int columnIndex, Timestamp value) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(int columnIndex, InputStream stream, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(int columnIndex, InputStream stream, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(int columnIndex, Reader reader, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateObject(int columnIndex, Object value, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateObject(int columnIndex, Object value) throws SQLException { throw unsupported(); }
	@Override public void updateNull(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public void updateBoolean(String columnLabel, boolean value) throws SQLException { throw unsupported(); }
	@Override public void updateByte(String columnLabel, byte value) throws SQLException { throw unsupported(); }
	@Override public void updateShort(String columnLabel, short value) throws SQLException { throw unsupported(); }
	@Override public void updateInt(String columnLabel, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateLong(String columnLabel, long length) throws SQLException { throw unsupported(); }
	@Override public void updateFloat(String columnLabel, float value) throws SQLException { throw unsupported(); }
	@Override public void updateDouble(String columnLabel, double value) throws SQLException { throw unsupported(); }
	@Override public void updateBigDecimal(String columnLabel, BigDecimal value) throws SQLException { throw unsupported(); }
	@Override public void updateString(String columnLabel, String value) throws SQLException { throw unsupported(); }
	@Override public void updateBytes(String columnLabel, byte[] value) throws SQLException { throw unsupported(); }
	@Override public void updateDate(String columnLabel, Date value) throws SQLException { throw unsupported(); }
	@Override public void updateTime(String columnLabel, Time value) throws SQLException { throw unsupported(); }
	@Override public void updateTimestamp(String columnLabel, Timestamp value) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(String columnLabel, InputStream stream, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(String columnLabel, InputStream stream, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(String columnLabel, Reader reader, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateObject(String columnLabel, Object value, int scaleOrLength) throws SQLException { throw unsupported(); }
	@Override public void updateObject(String columnLabel, Object value) throws SQLException { throw unsupported(); }
	@Override public void insertRow() throws SQLException { throw unsupported(); }
	@Override public void updateRow() throws SQLException { throw unsupported(); }
	@Override public void deleteRow() throws SQLException { throw unsupported(); }
	@Override public void refreshRow() throws SQLException { throw unsupported(); }
	@Override public void cancelRowUpdates() throws SQLException { throw unsupported(); }
	@Override public void moveToInsertRow() throws SQLException { throw unsupported(); }
	@Override public void moveToCurrentRow() throws SQLException { throw unsupported(); }
	@Override public Statement getStatement() throws SQLException { throw unsupported(); }
	@Override public Object getObject(int columnIndex, Map<String, Class<?>> map) throws SQLException { throw unsupported(); }
	@Override public Ref getRef(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Blob getBlob(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Clob getClob(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Array getArray(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Object getObject(String columnLabel, Map<String, Class<?>> map) throws SQLException { throw unsupported(); }
	@Override public Ref getRef(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Blob getBlob(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Clob getClob(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Array getArray(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Date getDate(String columnLabel, Calendar calendar) throws SQLException { throw unsupported(); }
	@Override public Time getTime(String columnLabel, Calendar calendar) throws SQLException { throw unsupported(); }
	@Override public Timestamp getTimestamp(String columnLabel, Calendar calendar) throws SQLException { throw unsupported(); }
	@Override public URL getURL(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public URL getURL(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public void updateRef(int columnIndex, Ref value) throws SQLException { throw unsupported(); }
	@Override public void updateRef(String columnLabel, Ref value) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(int columnIndex, Blob value) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(String columnLabel, Blob value) throws SQLException { throw unsupported(); }
	@Override public void updateClob(int columnIndex, Clob value) throws SQLException { throw unsupported(); }
	@Override public void updateClob(String columnLabel, Clob value) throws SQLException { throw unsupported(); }
	@Override public void updateArray(int columnIndex, Array value) throws SQLException { throw unsupported(); }
	@Override public void updateArray(String columnLabel, Array value) throws SQLException { throw unsupported(); }
	@Override public RowId getRowId(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public RowId getRowId(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public void updateRowId(int columnIndex, RowId value) throws SQLException { throw unsupported(); }
	@Override public void updateRowId(String columnLabel, RowId value) throws SQLException { throw unsupported(); }
	@Override public int getHoldability() throws SQLException { throw unsupported(); }
	@Override public void updateNString(int columnIndex, String value) throws SQLException { throw unsupported(); }
	@Override public void updateNString(String columnLabel, String value) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(int columnIndex, NClob value) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(String columnLabel, NClob value) throws SQLException { throw unsupported(); }
	@Override public NClob getNClob(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public NClob getNClob(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public SQLXML getSQLXML(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public SQLXML getSQLXML(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public void updateSQLXML(int columnIndex, SQLXML value) throws SQLException { throw unsupported(); }
	@Override public void updateSQLXML(String columnLabel, SQLXML value) throws SQLException { throw unsupported(); }
	@Override public String getNString(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public Reader getNCharacterStream(int columnIndex) throws SQLException { throw unsupported(); }
	@Override public Reader getNCharacterStream(String columnLabel) throws SQLException { throw unsupported(); }
	@Override public void updateNCharacterStream(int columnIndex, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateNCharacterStream(String columnLabel, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(int columnIndex, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(int columnIndex, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(int columnIndex, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(String columnLabel, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(String columnLabel, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(String columnLabel, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(int columnIndex, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(String columnLabel, InputStream stream, long length) throws SQLException { throw unsupported(); }
	@Override public void updateClob(int columnIndex, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateClob(String columnLabel, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(int columnIndex, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(String columnLabel, Reader reader, long length) throws SQLException { throw unsupported(); }
	@Override public void updateNCharacterStream(int columnIndex, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateNCharacterStream(String columnLabel, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(int columnIndex, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(int columnIndex, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(int columnIndex, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateAsciiStream(String columnLabel, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateBinaryStream(String columnLabel, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateCharacterStream(String columnLabel, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(int columnIndex, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateBlob(String columnLabel, InputStream stream) throws SQLException { throw unsupported(); }
	@Override public void updateClob(int columnIndex, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateClob(String columnLabel, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(int columnIndex, Reader reader) throws SQLException { throw unsupported(); }
	@Override public void updateNClob(String columnLabel, Reader reader) throws SQLException { throw unsupported(); }
	@Override public <T> T getObject(String columnLabel, Class<T> type) throws SQLException { throw unsupported(); }
}
