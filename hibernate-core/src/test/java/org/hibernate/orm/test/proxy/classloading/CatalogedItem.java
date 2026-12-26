package org.hibernate.orm.test.proxy.classloading;

/**
 * Inherits non-public methods from {@link Item}, which may belong to another runtime package.
 */
public class CatalogedItem extends Item {
	public String publicName() {
		return "public";
	}
}
