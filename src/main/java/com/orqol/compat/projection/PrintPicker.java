package com.orqol.compat.projection;

import static com.orqol.compat.projection.PrintArea.tr;
import com.orqol.OrQol;
import com.orqol.gui.MouseButtons;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Standalone area selector. The host owns the printer and its start/stop controls. */
public final class PrintPicker extends Screen {
	private final Screen parent;
	private final CraftCanvas canvas;

	public static void addButton(Object screen,List<Object> footer) {
		// File previews and groups have no single placement to crop. Leave
		// the exit control reachable even when the active area is paused.
		if (!PrintArea.active()) {
			try {
				if (CraftMap.field(screen,"loaded")==null || CraftMap.field(screen,"group")!=null) return;
			} catch (ReflectiveOperationException e) {
				OrQol.LOGGER.warn("[ORQoL] Cannot identify BuildPrint placement",e);
				return;
			}
		}
		addButton(screen,footer,tr("button"),tr("tip"),()->{
			var parent=(Screen)screen;
			CraftArea area=null;
			try {
				area=CraftMap.read(parent,CraftMap.bill(parent));
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				OrQol.LOGGER.warn("[ORQoL] BuildPrint area unavailable",e);
			}
			Minecraft.getInstance().gui.setScreen(new PrintPicker(parent,area));
		});
	}
	static void addButton(Object screen,List<Object> footer,Component label,Component tip,Runnable open) {
		try {
			var factory=screen.getClass().getSuperclass().getDeclaredMethod("button",Component.class,Runnable.class);
			factory.setAccessible(true);
			var button=factory.invoke(screen,label,open);
			button.getClass().getMethod("setTooltip",Tooltip.class).invoke(button,Tooltip.create(tip));
			footer.add(1,button);
		} catch (ReflectiveOperationException e) {
			OrQol.LOGGER.warn("[ORQoL] BuildPrint area button unavailable",e);
		}
	}
	private PrintPicker(Screen parent,CraftArea area) {
		super(tr("button"));
		this.parent=parent;
		canvas=area==null || area.grid==null ? null : new CraftCanvas(area);
		var previous=PrintArea.printing(area);
		if (previous!=null && area.full.contains(previous.x2(),previous.z2())) area.select(previous);
	}
	@Override protected void init() {
		if (canvas!=null) {
			canvas.cancel();
			canvas.layout(10,34,width-20,Math.max(1,height-80));
		}
		int w=Math.min(108,(width-20)/4),left=(width-4*w)/2;
		button(left,w,tr("whole"),()->{canvas.reset();canvas.area.select(canvas.area.full);}).active=canvas!=null;
		button(left+w,w,tr("apply"),()->{PrintArea.select(canvas.area,canvas.area.selection);onClose();}).active=canvas!=null;
		button(left+2*w,w,tr("off"),()->{PrintArea.clear();onClose();}).active=PrintArea.active();
		button(left+3*w,w,Component.translatable("gui.back"),this::onClose);
	}
	private Button button(int x,int w,Component name,Runnable action) {
		return addRenderableWidget(Button.builder(name,b->action.run()).bounds(x+1,height-27,w-2,20).build());
	}
	@Override public boolean isPauseScreen() { return false; }
	@Override public void onClose() {Minecraft.getInstance().gui.setScreen(parent);}
	@Override public void removed() {
		if (canvas!=null) {canvas.cancel();canvas.release();}
		setDragging(false);
		super.removed();
	}
	private void label(GuiGraphicsExtractor g,Component text,int y,int color) {
		var line=font.plainSubstrByWidth(text.getString(),Math.max(1,width-12));
		g.text(font,line,(width-font.width(line))/2,y,color,false);
	}
	@Override public void extractBackground(GuiGraphicsExtractor g,int mx,int my,float dt) {
		g.fill(0,0,width,height,0xee101b29);
		label(g,title,7,0xffffffff);
		if (canvas==null) {label(g,tr("place"),height/2,0xffffcc66);return;}
		label(g,tr("help"),20,0xffc0d7ed);
		canvas.draw(g,mx,my);
		var r=canvas.drag==null?canvas.area.selection:canvas.drag;
		int x=canvas.area.originX,z=canvas.area.originZ;
		label(g,tr("range",x+r.x(),x+r.x2(),z+r.z(),z+r.z2()),height-40,0xffb4edc9);
	}
	@Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
		if (canvas!=null && canvas.inside(e.x(),e.y())) {
			if (MouseButtons.isRight(e.button())) {canvas.reset();setDragging(false);return true;}
			if (MouseButtons.isLeft(e.button()) && canvas.begin(e.x(),e.y(),e.hasShiftDown())) {
				setDragging(true);
				return true;
			}
		}
		return super.mouseClicked(e,twice);
	}
	@Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
		if (canvas!=null && canvas.drag!=null && MouseButtons.isLeft(e.button())) {canvas.move(e.x(),e.y());return true;}
		return super.mouseDragged(e,dx,dy);
	}
	@Override public boolean mouseReleased(MouseButtonEvent e) {
		if (canvas!=null && canvas.drag!=null && MouseButtons.isLeft(e.button())) {
			canvas.finish(e.x(),e.y(),0);
			setDragging(false);
			return true;
		}
		return super.mouseReleased(e);
	}
	@Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
		if (canvas!=null && canvas.drag==null && canvas.inside(x,y) && dy!=0) {canvas.zoom(x,y,dy>0);return true;}
		return super.mouseScrolled(x,y,dx,dy);
	}
}
