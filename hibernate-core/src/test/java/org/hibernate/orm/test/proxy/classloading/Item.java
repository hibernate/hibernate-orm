package org.hibernate.orm.test.proxy.classloading;

/**
 * A superclass which tests define with its own class loader, apart from {@link CatalogedItem}.
 */
public class Item {
	protected String protectedName() {
		return "protected";
	}

	String packagePrivateName() {
		return "package-private";
	}
}
