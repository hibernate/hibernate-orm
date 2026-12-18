package org.hibernate.orm.test.proxy.classloading;

/**
 * An entity which tests define with a class loader that sees only part of Hibernate.
 */
public class RestrictedEntity {
	public String describe() {
		return "restricted";
	}
}
