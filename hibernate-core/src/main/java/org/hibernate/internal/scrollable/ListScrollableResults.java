package org.hibernate.internal.scrollable;

import java.util.List;

import org.hibernate.ScrollableResults;

/// Scrollable view of a materialized query result, including null results.
public final class ListScrollableResults<R> implements ScrollableResults<R> {
	private List<R> results;
	private int index = -1;

	public ListScrollableResults(List<R> results) {
		this.results = results;
	}

	@Override
	public R get() {
		checkOpen();
		return index < 0 || index >= results.size() ? null : results.get( index );
	}

	@Override
	public void close() {
		results = null;
	}

	@Override
	public boolean isClosed() {
		return results == null;
	}

	@Override
	public boolean next() {
		return moveTo( (long) index + 1 );
	}

	@Override
	public boolean previous() {
		return moveTo( (long) index - 1 );
	}

	@Override
	public boolean scroll(int positions) {
		return moveTo( (long) index + positions );
	}

	@Override
	public boolean position(int position) {
		checkOpen();
		return moveTo( position < 0 ? (long) results.size() + position : (long) position - 1 );
	}

	@Override
	public int getPosition() {
		checkOpen();
		return index < 0 || index >= results.size() ? 0 : index + 1;
	}

	@Override
	public boolean last() {
		return position( -1 );
	}

	@Override
	public boolean first() {
		return position( 1 );
	}

	@Override
	public void beforeFirst() {
		moveTo( -1 );
	}

	@Override
	public void afterLast() {
		checkOpen();
		moveTo( results.size() );
	}

	@Override
	public boolean isFirst() {
		return getPosition() == 1;
	}

	@Override
	public boolean isLast() {
		return getPosition() > 0 && index == results.size() - 1;
	}

	@Override
	public int getRowNumber() {
		return getPosition() - 1;
	}

	@Override
	public boolean setRowNumber(int rowNumber) {
		return position( rowNumber );
	}

	@Override
	public void setFetchSize(int fetchSize) {
		// The entire result has already been read.
	}

	private boolean moveTo(long target) {
		checkOpen();
		index = (int) Math.max( -1, Math.min( target, results.size() ) );
		return index >= 0 && index < results.size();
	}

	private void checkOpen() {
		if ( isClosed() ) {
			throw new IllegalStateException( "ScrollableResults is closed" );
		}
	}
}
