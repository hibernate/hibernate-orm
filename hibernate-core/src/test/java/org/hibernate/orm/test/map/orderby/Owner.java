package org.hibernate.orm.test.map.orderby;

import java.util.HashMap;
import java.util.Map;

public class Owner {
	private Long id;
	private Map<String, String> values = new HashMap<>();

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public Map<String, String> getValues() {
		return values;
	}

	public void setValues(Map<String, String> values) {
		this.values = values;
	}
}
