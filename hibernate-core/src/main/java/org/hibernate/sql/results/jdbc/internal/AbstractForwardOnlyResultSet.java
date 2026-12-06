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
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.Calendar;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.GregorianCalendar;
import java.util.TimeZone;
import jakarta.annotation.Nullable;

/**
 * A read-only, forward-only {@link ResultSet} of rows held in memory, which supports
 * access by column index only, and refuses everything else with a
 * {@link SQLFeatureNotSupportedException}.
 *
 * @since 8.1
 */
public abstract class AbstractForwardOnlyResultSet implements ResultSet {

	/**
	 * The instant, in milliseconds, of the given local date and time in the default time zone,
	 * or in the time zone of the given calendar, as the JDBC driver computes it: using the
	 * calendar of {@code java.sql}, which has Julian dates before 1582, and no local mean time,
	 * or using {@code java.time}. The two differ only for a date before 1582, or before the
	 * time zone adopted a standard time, and for a time repeated in an overlap of the time
	 * zone, which is the second for {@code java.sql}, and the first for {@code java.time}.
	 *
	 * @see org.hibernate.dialect.Dialect#convertsJdbcTemporalsUsingJavaTime()
	 */
	protected static long epochMillis(boolean javaTimeCalendar, LocalDateTime dateTime, @Nullable Calendar calendar) {
		final var timeZone = calendar == null ? TimeZone.getDefault() : calendar.getTimeZone();
		if ( javaTimeCalendar ) {
			return dateTime.atZone( timeZone.toZoneId() ).toEpochSecond() * 1000;
		}
		else {
			final var sqlCalendar = new GregorianCalendar( timeZone );
			sqlCalendar.clear();
			sqlCalendar.set(
					dateTime.getYear(),
					dateTime.getMonthValue() - 1,
					dateTime.getDayOfMonth(),
					dateTime.getHour(),
					dateTime.getMinute(),
					dateTime.getSecond()
			);
			return sqlCalendar.getTimeInMillis();
		}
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

	private SQLException unsupported() {
		return new SQLFeatureNotSupportedException( "Not supported by " + getClass().getSimpleName() );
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
