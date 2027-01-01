package de.esolutions.fw.dsi;

import java.util.Hashtable;
import org.dsi.ifc.base.DSIBase;
import org.dsi.ifc.base.ServiceAdmin;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;

/** Takes the place of Audi's class of the same name, which connects the HMI to the other programs of the unit.
 *  This one connects it to the simulated car. Like all code
 *  on this side it may only use Java classes the car has. */
public class AdapterActivator implements BundleActivator, ServiceAdmin {
    public static volatile BundleContext bundleContext;
    public void start(BundleContext c) throws Exception { bundleContext = c; emu.CarSim.current.listenersFrom(c); c.registerService(ServiceAdmin.class.getName(), this, new Hashtable()); }
    public void stop(BundleContext c) { }
    public boolean startService(String name, int instance) {
        try { Hashtable d = new Hashtable(); d.put(DSIBase.DEVICE_NAME, name); d.put(DSIBase.DEVICE_INSTANCE, new Integer(instance)); bundleContext.registerService(name, emu.CarSim.current.service(Class.forName(name), instance), d); return true; }
        catch (ClassNotFoundException e) { emu.Guard.note("service", "unknown car service ".concat(name)); return false; }
    }
    public boolean stopService(String name, int instance) { return true; }
}
