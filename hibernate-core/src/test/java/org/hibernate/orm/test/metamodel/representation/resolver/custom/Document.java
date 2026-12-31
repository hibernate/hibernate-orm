package org.hibernate.orm.test.metamodel.representation.resolver.custom;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A managed type representation that is neither a POJO nor a {@code java.util.Map}: a typed bag of
 * attribute values, as a language runtime might provide.
 */
public final class Document {
	private final String type;
	private final Map<String, Object> values = new LinkedHashMap<>();

	public Document(String type) {
		this.type = type;
	}

	public String getType() {
		return type;
	}

	public Object get(String attribute) {
		return values.get( attribute );
	}

	public Document set(String attribute, Object value) {
		values.put( attribute, value );
		return this;
	}

	@Override
	public String toString() {
		return type + values;
	}
}
