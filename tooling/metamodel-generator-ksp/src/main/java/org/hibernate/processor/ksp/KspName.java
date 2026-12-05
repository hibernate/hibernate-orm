package org.hibernate.processor.ksp;

import javax.lang.model.element.Name;

record KspName(String value) implements Name {

	static final KspName EMPTY = new KspName( "" );

	@Override
	public boolean contentEquals(CharSequence other) {
		return value.contentEquals( other );
	}

	@Override
	public int length() {
		return value.length();
	}

	@Override
	public char charAt(int index) {
		return value.charAt( index );
	}

	@Override
	public CharSequence subSequence(int start, int end) {
		return value.subSequence( start, end );
	}

	@Override
	public String toString() {
		return value;
	}
}
