package org.hibernate.sql.results.jdbc.internal;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Calendar;
import java.util.UUID;

import jakarta.annotation.Nullable;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;

import static org.hibernate.type.SqlTypes.isCharacterType;
import static org.hibernate.type.SqlTypes.isIntegral;
import static org.hibernate.type.SqlTypes.isNumericOrDecimal;

/**
 * A read-only, forward-only {@link ResultSet} over a PostgreSQL record of one array per column,
 * received in the binary wire format, for example, the result of
 * {@code row(array_agg(id order by id), array_agg(name order by id))}, whose n-th row is the
 * n-th element of every array.
 * <p>
 * Unlike its text form, the binary form of an anonymous record is self-describing: it carries
 * the type OID of every array, and every array the type OID of its elements. PgJDBC sends a
 * {@code record} in binary form when it is listed in {@code binaryTransferEnable}, and the
 * statement is prepared on the server, so it must be connected with
 * {@code binaryTransferEnable=2249&prepareThreshold=-1}.
 * <p>
 * Wire formats, with every integer big-endian:
 * <pre>
 *   record: int32 ncols, then per column: int32 typeOid, int32 len (-1 = NULL), byte[len]
 *   array : int32 ndim, int32 hasNull, int32 elemOid, {int32 dim, int32 lowerBound} x ndim,
 *           then per element: int32 len (-1 = NULL), byte[len]
 * </pre>
 * Every array has a cursor, and {@link #next()} only moves every cursor to the next element,
 * and a getter decodes the element of its column, using the type OID of the elements, into the
 * type it returns, so that a value is neither decoded unless it is read, nor boxed. Like
 * {@link JsonArrayResultSet}, it supports access by column index, using the getter the
 * extractor of the column calls on PostgreSQL, and refuses any other access.
 *
 * @since 8.1
 */
public class PostgreSQLColumnArraysResultSet extends AbstractForwardOnlyResultSet {
	public static final int RECORD_OID = 2249;

	private static final int BOOL = 16;
	private static final int BYTEA = 17;
	private static final int CHAR = 18;
	private static final int NAME = 19;
	private static final int INT8 = 20;
	private static final int INT2 = 21;
	private static final int INT4 = 23;
	private static final int TEXT = 25;
	private static final int FLOAT4 = 700;
	private static final int FLOAT8 = 701;
	private static final int BPCHAR = 1042;
	private static final int VARCHAR = 1043;
	private static final int DATE = 1082;
	private static final int TIME = 1083;
	private static final int TIMESTAMP = 1114;
	private static final int TIMESTAMPTZ = 1184;
	private static final int NUMERIC = 1700;
	private static final int UUID_OID = 2950;

	private static final LocalDate POSTGRES_EPOCH_DATE = LocalDate.of( 2000, 1, 1 );
	private static final LocalDateTime POSTGRES_EPOCH = POSTGRES_EPOCH_DATE.atStartOfDay();
	// 2000-01-01T00:00Z in microseconds since 1970-01-01T00:00Z
	private static final long POSTGRES_EPOCH_MICROS = 946_684_800_000_000L;
	private static final BigInteger NUMERIC_BASE = BigInteger.valueOf( 10_000 );

	/**
	 * Can a value of the given SQL type be read back from a binary record?
	 */
	public static boolean supportsSqlType(int sqlTypeCode) {
		return switch ( sqlTypeCode ) {
			case SqlTypes.BIT, SqlTypes.BOOLEAN,
					SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT,
					SqlTypes.REAL, SqlTypes.FLOAT, SqlTypes.DOUBLE, SqlTypes.NUMERIC, SqlTypes.DECIMAL,
					SqlTypes.CHAR, SqlTypes.NCHAR, SqlTypes.VARCHAR, SqlTypes.NVARCHAR, SqlTypes.ENUM,
					SqlTypes.LONGVARCHAR, SqlTypes.LONGNVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONG32NVARCHAR,
					SqlTypes.DATE, SqlTypes.TIME, SqlTypes.TIMESTAMP,
					SqlTypes.LOCAL_DATE, SqlTypes.LOCAL_TIME, SqlTypes.LOCAL_DATE_TIME,
					SqlTypes.TIMESTAMP_UTC, SqlTypes.TIMESTAMP_WITH_TIMEZONE,
					SqlTypes.UUID,
					SqlTypes.BINARY, SqlTypes.VARBINARY, SqlTypes.LONGVARBINARY, SqlTypes.LONG32VARBINARY -> true;
			default -> false;
		};
	}

	private final ByteBuffer buffer;
	private final int[] columnTypes;
	private final boolean javaTimeCalendar;
	// the element type OID, and the offset of the next element, and the end, of the array of each column
	private final int[] oids;
	private final int[] cursors;
	private final int[] ends;
	// the offset in the buffer, and the length, or -1 for null, of the element of each column in the current row
	private final int[] offsets;
	private final int[] lengths;
	private int remaining;
	private int rowNumber;
	private boolean onRow;
	private boolean wasNull;

	public PostgreSQLColumnArraysResultSet(byte[] value, int[] columnTypes, boolean javaTimeCalendar)
			throws SQLException {
		if ( value.length > 0 && value[0] == '(' ) {
			throw new SQLException( "A record was received in text format, PgJDBC must be connected with"
					+ " binaryTransferEnable=2249&prepareThreshold=-1" );
		}
		this.buffer = ByteBuffer.wrap( value );
		this.javaTimeCalendar = javaTimeCalendar;
		final int columns = columnTypes.length;
		this.columnTypes = new int[columns];
		for ( int i = 0; i < columns; i++ ) {
			this.columnTypes[i] = standardType( columnTypes[i] );
		}
		this.oids = new int[columns];
		this.cursors = new int[columns];
		this.ends = new int[columns];
		this.offsets = new int[columns];
		this.lengths = new int[columns];
		try {
			if ( buffer.getInt() != columns ) {
				throw malformed( "a record of " + columns + " arrays" );
			}
			// the number of elements of every array, or -1 before the first array
			int rows = -1;
			for ( int i = 0; i < columns; i++ ) {
				buffer.getInt(); // the array type OID
				final int length = buffer.getInt();
				final int elements;
				if ( length < 0 ) {
					// the arrays of an empty collection are null
					elements = 0;
					ends[i] = buffer.position();
				}
				else {
					ends[i] = buffer.position() + length;
					final int dimensions = buffer.getInt();
					buffer.getInt(); // has nulls
					oids[i] = buffer.getInt();
					if ( dimensions == 0 ) {
						elements = 0;
					}
					else if ( dimensions == 1 ) {
						elements = buffer.getInt();
						buffer.getInt(); // lower bound
					}
					else {
						throw malformed( "a one dimensional array" );
					}
				}
				if ( rows >= 0 && elements != rows ) {
					throw malformed( "arrays of " + rows + " elements" );
				}
				rows = elements;
				cursors[i] = buffer.position();
				buffer.position( ends[i] );
			}
			if ( buffer.hasRemaining() ) {
				throw malformed( "the end of the record" );
			}
			remaining = Math.max( rows, 0 );
		}
		catch (RuntimeException e) {
			throw malformed( "a record of arrays" );
		}
	}

	private static int standardType(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.LOCAL_DATE -> SqlTypes.DATE;
			case SqlTypes.LOCAL_TIME -> SqlTypes.TIME;
			case SqlTypes.LOCAL_DATE_TIME -> SqlTypes.TIMESTAMP;
			case SqlTypes.TIMESTAMP_WITH_TIMEZONE -> SqlTypes.TIMESTAMP_UTC;
			case SqlTypes.LONG32VARCHAR -> SqlTypes.LONGVARCHAR;
			case SqlTypes.LONG32NVARCHAR -> SqlTypes.LONGNVARCHAR;
			case SqlTypes.ENUM -> SqlTypes.VARCHAR;
			case SqlTypes.BINARY, SqlTypes.LONGVARBINARY, SqlTypes.LONG32VARBINARY -> SqlTypes.VARBINARY;
			default -> jdbcTypeCode;
		};
	}

	private SQLException malformed(String expected) {
		// the value is not part of the message, since it holds the values of every row
		return new SQLException( "Malformed binary record of arrays, expected " + expected + " after row " + rowNumber );
	}

	/**
	 * Moves the cursor of every array to its next element, without decoding it.
	 */
	@Override
	public boolean next() throws SQLException {
		onRow = false;
		if ( remaining == 0 ) {
			return false;
		}
		for ( int i = 0; i < cursors.length; i++ ) {
			final int cursor = cursors[i];
			if ( cursor + 4 > ends[i] ) {
				throw malformed( "an element" );
			}
			final int length = buffer.getInt( cursor );
			offsets[i] = cursor + 4;
			lengths[i] = length;
			cursors[i] = cursor + 4 + Math.max( length, 0 );
			if ( cursors[i] > ends[i] ) {
				throw malformed( "an element" );
			}
		}
		remaining--;
		rowNumber++;
		onRow = true;
		return true;
	}

	/**
	 * Whether the element of the column is null, which is remembered for {@link #wasNull()}.
	 */
	private boolean isNull(int columnIndex) throws SQLException {
		if ( !onRow ) {
			throw new SQLException( "No current row" );
		}
		else if ( columnIndex < 1 || columnIndex > oids.length ) {
			throw new SQLException( "Column " + columnIndex + " is not one of the " + oids.length + " columns of the row" );
		}
		wasNull = lengths[columnIndex - 1] < 0;
		return wasNull;
	}

	private int type(int columnIndex) {
		return columnTypes[columnIndex - 1];
	}

	private int oid(int columnIndex) {
		return oids[columnIndex - 1];
	}

	private int offset(int columnIndex) {
		return offsets[columnIndex - 1];
	}

	private SQLException unsupported(String getter, int columnIndex) {
		return new SQLFeatureNotSupportedException( getter + "() is not supported for column " + columnIndex
				+ " of type " + JdbcTypeNameMapper.getTypeName( type( columnIndex ) )
				+ " by a result set of binary arrays" );
	}

	private static SQLException invalid(String type, int columnIndex) {
		// the value is not part of the message
		return new SQLDataException( "The value of column " + columnIndex + " is not " + type );
	}

	private static boolean isBoolean(int type) {
		return type == SqlTypes.BOOLEAN || type == SqlTypes.BIT;
	}

	@Override
	public boolean wasNull() {
		return wasNull;
	}

	@Override
	public int getRow() {
		return onRow ? rowNumber : 0;
	}

	// ~~~ decoding a field

	private boolean isInteger(int columnIndex) {
		final int oid = oid( columnIndex );
		return oid == INT2 || oid == INT4 || oid == INT8 || oid == BOOL;
	}

	/**
	 * The value of a field of type {@code int2}, {@code int4}, {@code int8}, or {@code bool}.
	 */
	private long integer(int columnIndex) {
		final int offset = offset( columnIndex );
		return switch ( oid( columnIndex ) ) {
			case INT2 -> buffer.getShort( offset );
			case INT4 -> buffer.getInt( offset );
			case INT8 -> buffer.getLong( offset );
			default -> buffer.get( offset ) != 0 ? 1 : 0;
		};
	}

	/**
	 * {@code numeric_send}: int16 ndigits, weight, sign, dscale, then ndigits base 10000 digits.
	 */
	private BigDecimal numeric(int columnIndex) throws SQLException {
		int offset = offset( columnIndex );
		final int digits = buffer.getShort( offset );
		final int weight = buffer.getShort( offset + 2 );
		final int sign = buffer.getShort( offset + 4 ) & 0xFFFF;
		final int scale = buffer.getShort( offset + 6 );
		if ( sign != 0x0000 && sign != 0x4000 ) {
			// NaN or an infinity
			throw invalid( "a finite number", columnIndex );
		}
		offset += 8;
		final BigDecimal value;
		if ( digits <= 4 ) {
			// up to 16 decimal digits fit in a long
			long unscaled = 0;
			for ( int i = 0; i < digits; i++ ) {
				unscaled = unscaled * 10_000 + buffer.getShort( offset + 2 * i );
			}
			value = BigDecimal.valueOf( sign == 0x4000 ? -unscaled : unscaled, ( digits - weight - 1 ) * 4 );
		}
		else {
			BigInteger unscaled = BigInteger.ZERO;
			for ( int i = 0; i < digits; i++ ) {
				unscaled = unscaled.multiply( NUMERIC_BASE ).add( BigInteger.valueOf( buffer.getShort( offset + 2 * i ) ) );
			}
			value = new BigDecimal( sign == 0x4000 ? unscaled.negate() : unscaled, ( digits - weight - 1 ) * 4 );
		}
		// the last digit is the one of weight (weight - digits + 1), and digits after the scale are zeros
		return value.setScale( scale );
	}

	private BigDecimal decimal(int columnIndex) throws SQLException {
		if ( isInteger( columnIndex ) ) {
			return BigDecimal.valueOf( integer( columnIndex ) );
		}
		else if ( oid( columnIndex ) == NUMERIC ) {
			return numeric( columnIndex );
		}
		else {
			throw invalid( "a number", columnIndex );
		}
	}

	private String text(int columnIndex) {
		return new String( buffer.array(), offset( columnIndex ), lengths[columnIndex - 1], StandardCharsets.UTF_8 );
	}

	private boolean isText(int columnIndex) {
		return switch ( oid( columnIndex ) ) {
			case TEXT, VARCHAR, BPCHAR, NAME, CHAR -> true;
			// a value of a type which isn't built in, for example, an enum, is the text of its label
			default -> !isBuiltIn( oid( columnIndex ) );
		};
	}

	private static boolean isBuiltIn(int oid) {
		return switch ( oid ) {
			case BOOL, BYTEA, INT8, INT2, INT4, FLOAT4, FLOAT8, DATE, TIME, TIMESTAMP, TIMESTAMPTZ, NUMERIC, UUID_OID ->
					true;
			default -> false;
		};
	}

	// ~~~ strings

	@Override
	public String getString(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( !isCharacterType( type ) && !isIntegral( type ) && type != SqlTypes.UUID ) {
			throw unsupported( "getString", columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return null;
		}
		else if ( isCharacterType( type ) && isText( columnIndex ) ) {
			return text( columnIndex );
		}
		else if ( isIntegral( type ) && isInteger( columnIndex ) ) {
			return Long.toString( integer( columnIndex ) );
		}
		else if ( type == SqlTypes.UUID && oid( columnIndex ) == UUID_OID ) {
			return uuid( columnIndex ).toString();
		}
		else {
			throw invalid( "a string", columnIndex );
		}
	}

	@Override
	public String getNString(int columnIndex) throws SQLException {
		return getString( columnIndex );
	}

	// ~~~ booleans and numbers

	@Override
	public boolean getBoolean(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( !isBoolean( type ) && !isIntegral( type ) ) {
			throw unsupported( "getBoolean", columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return false;
		}
		else if ( isInteger( columnIndex ) ) {
			final long value = integer( columnIndex );
			if ( value == 0 || value == 1 ) {
				return value == 1;
			}
		}
		throw invalid( "a boolean", columnIndex );
	}

	/**
	 * The integer value of the column, which must be in the given range. A fraction is not rounded.
	 */
	private long integer(String getter, int columnIndex, long min, long max, String typeName) throws SQLException {
		final int type = type( columnIndex );
		if ( !isBoolean( type ) && !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return 0;
		}
		final long value;
		if ( isInteger( columnIndex ) ) {
			value = integer( columnIndex );
		}
		else {
			try {
				value = decimal( columnIndex ).longValueExact();
			}
			catch (ArithmeticException e) {
				throw invalid( typeName, columnIndex );
			}
		}
		if ( value < min || value > max ) {
			throw invalid( typeName, columnIndex );
		}
		return value;
	}

	@Override
	public byte getByte(int columnIndex) throws SQLException {
		return (byte) integer( "getByte", columnIndex, Byte.MIN_VALUE, Byte.MAX_VALUE, "a byte" );
	}

	@Override
	public short getShort(int columnIndex) throws SQLException {
		return (short) integer( "getShort", columnIndex, Short.MIN_VALUE, Short.MAX_VALUE, "a short" );
	}

	@Override
	public int getInt(int columnIndex) throws SQLException {
		return (int) integer( "getInt", columnIndex, Integer.MIN_VALUE, Integer.MAX_VALUE, "an int" );
	}

	@Override
	public long getLong(int columnIndex) throws SQLException {
		return integer( "getLong", columnIndex, Long.MIN_VALUE, Long.MAX_VALUE, "a long" );
	}

	@Override
	public BigDecimal getBigDecimal(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( "getBigDecimal", columnIndex );
		}
		return isNull( columnIndex ) ? null : decimal( columnIndex );
	}

	/**
	 * The value of the column, if it has the given floating point type, or an exact numeric type.
	 */
	private double floatingPoint(String getter, int columnIndex, boolean ofType) throws SQLException {
		final int type = type( columnIndex );
		if ( !ofType && !isIntegral( type ) && !isNumericOrDecimal( type ) ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return 0;
		}
		return switch ( oid( columnIndex ) ) {
			case FLOAT4 -> buffer.getFloat( offset( columnIndex ) );
			case FLOAT8 -> buffer.getDouble( offset( columnIndex ) );
			case INT2, INT4, INT8 -> integer( columnIndex );
			case NUMERIC -> numeric( columnIndex ).doubleValue();
			default -> throw invalid( "a number", columnIndex );
		};
	}

	@Override
	public float getFloat(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( oid( columnIndex ) == FLOAT4 && ( type == SqlTypes.REAL || type == SqlTypes.FLOAT ) ) {
			// not widened to a double and back
			return isNull( columnIndex ) ? 0 : buffer.getFloat( offset( columnIndex ) );
		}
		return (float) floatingPoint( "getFloat", columnIndex, type == SqlTypes.REAL || type == SqlTypes.FLOAT );
	}

	@Override
	public double getDouble(int columnIndex) throws SQLException {
		return floatingPoint( "getDouble", columnIndex, type( columnIndex ) == SqlTypes.DOUBLE );
	}

	// ~~~ binary and UUID

	@Override
	public byte[] getBytes(int columnIndex) throws SQLException {
		if ( type( columnIndex ) != SqlTypes.VARBINARY ) {
			throw unsupported( "getBytes", columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return null;
		}
		else if ( oid( columnIndex ) != BYTEA ) {
			throw invalid( "binary", columnIndex );
		}
		final int offset = offset( columnIndex );
		final byte[] bytes = new byte[lengths[columnIndex - 1]];
		System.arraycopy( buffer.array(), offset, bytes, 0, bytes.length );
		return bytes;
	}

	private UUID uuid(int columnIndex) {
		final int offset = offset( columnIndex );
		return new UUID( buffer.getLong( offset ), buffer.getLong( offset + 8 ) );
	}

	private @Nullable UUID uuid(String getter, int columnIndex) throws SQLException {
		if ( type( columnIndex ) != SqlTypes.UUID ) {
			throw unsupported( getter, columnIndex );
		}
		else if ( isNull( columnIndex ) ) {
			return null;
		}
		else if ( oid( columnIndex ) != UUID_OID ) {
			throw invalid( "a UUID", columnIndex );
		}
		return uuid( columnIndex );
	}

	// ~~~ dates and times

	/**
	 * Checks that the column has one of the given types, and whether its value is null.
	 */
	private boolean isNullTemporal(String getter, int columnIndex, int type, int otherType) throws SQLException {
		final int columnType = type( columnIndex );
		if ( columnType != type && columnType != otherType ) {
			throw unsupported( getter, columnIndex );
		}
		return isNull( columnIndex );
	}

	private LocalDate date(int columnIndex) throws SQLException {
		if ( oid( columnIndex ) != DATE ) {
			throw invalid( "a date", columnIndex );
		}
		return POSTGRES_EPOCH_DATE.plusDays( buffer.getInt( offset( columnIndex ) ) );
	}

	private @Nullable LocalDate localDate(String getter, int columnIndex) throws SQLException {
		return isNullTemporal( getter, columnIndex, SqlTypes.DATE, SqlTypes.DATE ) ? null : date( columnIndex );
	}

	private @Nullable LocalTime localTime(String getter, int columnIndex) throws SQLException {
		if ( isNullTemporal( getter, columnIndex, SqlTypes.TIME, SqlTypes.TIMESTAMP ) ) {
			return null;
		}
		final long micros = buffer.getLong( offset( columnIndex ) );
		return switch ( oid( columnIndex ) ) {
			case TIME -> LocalTime.ofNanoOfDay( micros * 1_000 );
			case TIMESTAMP -> POSTGRES_EPOCH.plus( micros, ChronoUnit.MICROS ).toLocalTime();
			default -> throw invalid( "a time", columnIndex );
		};
	}

	private @Nullable LocalDateTime localDateTime(String getter, int columnIndex) throws SQLException {
		if ( isNullTemporal( getter, columnIndex, SqlTypes.TIMESTAMP, SqlTypes.DATE ) ) {
			return null;
		}
		return switch ( oid( columnIndex ) ) {
			case TIMESTAMP -> POSTGRES_EPOCH.plus( buffer.getLong( offset( columnIndex ) ), ChronoUnit.MICROS );
			case DATE -> date( columnIndex ).atStartOfDay();
			default -> throw invalid( "a timestamp", columnIndex );
		};
	}

	/**
	 * The microseconds since 1970-01-01T00:00Z of a {@code timestamptz}.
	 */
	private long epochMicros(String getter, int columnIndex) throws SQLException {
		if ( oid( columnIndex ) != TIMESTAMPTZ ) {
			throw invalid( "a timestamp with time zone", columnIndex );
		}
		return POSTGRES_EPOCH_MICROS + buffer.getLong( offset( columnIndex ) );
	}

	private @Nullable OffsetDateTime offsetDateTime(String getter, int columnIndex) throws SQLException {
		if ( isNullTemporal( getter, columnIndex, SqlTypes.TIMESTAMP_UTC, SqlTypes.TIMESTAMP_UTC ) ) {
			return null;
		}
		return OffsetDateTime.ofInstant(
				Instant.EPOCH.plus( epochMicros( getter, columnIndex ), ChronoUnit.MICROS ),
				ZoneOffset.UTC
		);
	}

	@Override
	public Date getDate(int columnIndex) throws SQLException {
		return getDate( columnIndex, null );
	}

	@Override
	public Date getDate(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		final var date = localDate( "getDate", columnIndex );
		return date == null ? null : new Date( epochMillis( javaTimeCalendar, date.atStartOfDay(), calendar ) );
	}

	@Override
	public Time getTime(int columnIndex) throws SQLException {
		return getTime( columnIndex, null );
	}

	@Override
	public Time getTime(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		final var time = localTime( "getTime", columnIndex );
		return time == null ? null
				: new Time( epochMillis( javaTimeCalendar, time.atDate( LocalDate.EPOCH ), calendar )
						+ time.getNano() / 1_000_000 );
	}

	@Override
	public Timestamp getTimestamp(int columnIndex) throws SQLException {
		return getTimestamp( columnIndex, null );
	}

	@Override
	public Timestamp getTimestamp(int columnIndex, @Nullable Calendar calendar) throws SQLException {
		if ( type( columnIndex ) == SqlTypes.TIMESTAMP_UTC ) {
			if ( isNull( columnIndex ) ) {
				return null;
			}
			final long micros = epochMicros( "getTimestamp", columnIndex );
			final var timestamp = new Timestamp( Math.floorDiv( micros, 1_000 ) );
			timestamp.setNanos( (int) Math.floorMod( micros, 1_000_000 ) * 1_000 );
			return timestamp;
		}
		final var dateTime = localDateTime( "getTimestamp", columnIndex );
		if ( dateTime == null ) {
			return null;
		}
		final var timestamp = new Timestamp( epochMillis( javaTimeCalendar, dateTime, calendar ) );
		timestamp.setNanos( dateTime.getNano() );
		return timestamp;
	}

	// ~~~ objects

	private <T> @Nullable T nullable(T value) {
		return wasNull ? null : value;
	}

	@Override
	public Object getObject(int columnIndex) throws SQLException {
		final int type = type( columnIndex );
		if ( isCharacterType( type ) ) {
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
			case SqlTypes.UUID -> uuid( "getObject", columnIndex );
			case SqlTypes.VARBINARY -> getBytes( columnIndex );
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
		else if ( type == OffsetDateTime.class ) {
			object = offsetDateTime( "getObject", columnIndex );
		}
		else if ( type == UUID.class ) {
			object = uuid( "getObject", columnIndex );
		}
		else if ( type == byte[].class ) {
			object = getBytes( columnIndex );
		}
		else {
			throw unsupported( "getObject", columnIndex );
		}
		return type.cast( object );
	}
}
