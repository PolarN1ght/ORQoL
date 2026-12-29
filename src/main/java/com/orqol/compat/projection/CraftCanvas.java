package com.orqol.compat.projection;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import static com.orqol.compat.projection.CraftArea.Rect;

/** North-up map. Mouse positions, the bright outline and crop all use the
 * same integral bounds, including the last row and column of non-square maps. */
final class CraftCanvas {
	private static final Identifier ID=Identifier.fromNamespaceAndPath("orqol","craft/area");
	final CraftArea area;
	int x,y,w,h;
	private int left,top,width,depth,pw,ph;
	private enum Gesture { DRAW, MOVE, NW, NE, SW, SE }
	private Gesture gesture;
	private double pressX,pressY;
	private boolean freeDraw;
	private boolean uploaded;
	Rect drag;
	CraftCanvas(CraftArea area) { this.area=area;reset(); }
	void reset() {cancel();left=top=0;width=area.width;depth=area.depth;}
	void layout(int x,int y,int width,int height) {
		double scale=Math.min((double)width/this.width,(double)height/depth);
		w=Math.max(1,(int)Math.round(this.width*scale));
		h=Math.max(1,(int)Math.round(depth*scale));
		this.x=x+(width-w)/2;
		this.y=y+(height-h)/2;
	}
	boolean inside(double mx,double my) {return mx>=x && mx<x+w && my>=y && my<y+h;}
	int col(double mx) {return left+Math.clamp((int)((mx-x)*width/w),0,width-1);}
	int row(double my) {return top+Math.clamp((int)((my-y)*depth/h),0,depth-1);}
	// Hit-test the same screen-space edges used for painting. A handle
	// straddles the rim of the image, including at the top-left of the map.
	private int edgeX(int col) {return x+Math.round((float)(col-left)*w/width);}
	private int edgeZ(int row) {return y+Math.round((float)(row-top)*h/depth);}
	private Gesture hit(double mx,double my) {
		if (mx<x-3 || mx>x+w+3 || my<y-3 || my>y+h+3) return null;
		var r=area.selection;
		// The initial full view must allow a new rectangle from any cell.
		if (!r.equals(area.full)) {
			int l=edgeX(r.x()),t=edgeZ(r.z());
			int u=Math.max(l+1,edgeX(r.x2()+1)),v=Math.max(t+1,edgeZ(r.z2()+1));
			boolean west=mx<(l+u)*.5,north=my<(t+v)*.5;
			int cornerX=west?l:u,cornerZ=north?t:v;
			double dx=west?mx-l:u-mx,dy=north?my-t:v-my;
			if (cornerX>=x && cornerX<=x+w && cornerZ>=y && cornerZ<=y+h
					&& dx>=-3 && dx<=Math.min(4,(u-l)/3.0) && dy>=-3 && dy<=Math.min(4,(v-t)/3.0))
				return north?(west?Gesture.NW:Gesture.NE):(west?Gesture.SW:Gesture.SE);
			if (mx>=l-1 && mx<u+1 && my>=t-1 && my<v+1 && mx>=x-1 && mx<=x+w && my>=y-1 && my<=y+h)
				return Gesture.MOVE;
		}
		return inside(mx,my)?Gesture.DRAW:null;
	}
	boolean begin(double mx,double my,boolean shift) {
		gesture=shift && inside(mx,my)?Gesture.DRAW:hit(mx,my);
		if (gesture==null) {drag=null;return false;}
		pressX=mx;
		pressY=my;
		freeDraw=shift;
		move(mx,my);
		return true;
	}
	void move(double mx,double my) {
		if (gesture==Gesture.DRAW) {
			drag=Rect.corners(col(pressX),row(pressY),col(mx),row(my));
			return;
		}
		var r=area.selection;
		// Deltas are relative to the press so clamping at a boundary is
		// reversible and repeated mouse events never accumulate rounding.
		int dx=(int)Math.round((mx-pressX)*width/w),dz=(int)Math.round((my-pressY)*depth/h);
		if (gesture==Gesture.MOVE) {
			dx=Math.clamp(dx,-r.x(),area.width-1-r.x2());
			dz=Math.clamp(dz,-r.z(),area.depth-1-r.z2());
			drag=new Rect(r.x()+dx,r.z()+dz,r.x2()+dx,r.z2()+dz);
			return;
		}
		boolean west=gesture==Gesture.NW || gesture==Gesture.SW;
		boolean north=gesture==Gesture.NW || gesture==Gesture.NE;
		int a=Math.clamp((west?r.x():r.x2())+dx,0,area.width-1);
		int b=Math.clamp((north?r.z():r.z2())+dz,0,area.depth-1);
		drag=Rect.corners(west?r.x2():r.x(),north?r.z2():r.z(),a,b);
	}
	int finish(double mx,double my,int preset) {
		move(mx,my);
		if (gesture==Gesture.DRAW && !freeDraw && preset>0 && drag.width()==1 && drag.depth()==1) {
			area.selectTile(drag.x(),drag.z(),preset);
		} else if (!drag.equals(area.selection)) {
			area.select(drag);
			if (gesture!=Gesture.MOVE) preset=0;
		}
		cancel();
		return preset;
	}
	void cancel() {gesture=null;drag=null;}
	void zoom(double mx,double my,boolean in) {
		int cx=col(mx),cz=row(my);
		double ratio=in ? 0.5 : 2;
		width=Math.clamp((int)Math.ceil(width*ratio),Math.min(8,area.width),area.width);
		depth=Math.clamp((int)Math.ceil(depth*ratio),Math.min(8,area.depth),area.depth);
		left=Math.clamp(cx-(int)((mx-x)*width/w),0,area.width-width);
		top=Math.clamp(cz-(int)((my-y)*depth/h),0,area.depth-depth);
	}
	void release() {
		if (uploaded) Minecraft.getInstance().getTextureManager().release(ID);
		uploaded=false;
	}
	private void upload() {
		pw=Math.min(2048,area.width);
		ph=Math.min(2048,area.depth);
		var image=new NativeImage(pw,ph,true);
		for (int z=0;z<ph;z++) for (int x=0;x<pw;x++) {
			int i=(int)((long)z*area.depth/ph)*area.width+(int)((long)x*area.width/pw);
			int color=area.pixels[i];
			if (color==0) color=((x/8+z/8)&1)==0?0xff142433:0xff1a2b3b;
			else if (!area.needs(i)) color=0xff000000|((color&0xfefefe)>>1);
			if (area.covered.get(i)) color=0xff000000|(((color&0xfcfcfc)>>2)+0x165c49);
			image.setPixel(x,z,color);
		}
		Minecraft.getInstance().getTextureManager().register(ID,new DynamicTexture(()->"OR+ area",image));
		uploaded=true;
	}
	static void frame(GuiGraphicsExtractor g,int x,int y,int w,int h,int color) {
		g.fill(x,y,x+w,y+1,color);
		g.fill(x,y+h-1,x+w,y+h,color);
		g.fill(x,y,x+1,y+h,color);
		g.fill(x+w-1,y,x+w,y+h,color);
	}
	void draw(GuiGraphicsExtractor g,int mx,int my) {
		if (!uploaded) upload();
		g.blit(RenderPipelines.GUI_TEXTURED,ID,x,y,(float)left*pw/area.width,(float)top*ph/area.depth,w,h,
			Math.max(1,Math.round((float)width*pw/area.width)),Math.max(1,Math.round((float)depth*ph/area.depth)),pw,ph);
		var r=drag==null ? area.selection : drag;
		int l=edgeX(r.x()),t=edgeZ(r.z());
		int u=Math.max(l+1,edgeX(r.x2()+1)),v=Math.max(t+1,edgeZ(r.z2()+1));
		var mode=gesture==null?hit(mx,my):gesture;
		if (mode!=null) g.requestCursor(switch(mode) {
			case MOVE -> CursorTypes.RESIZE_ALL;
			case DRAW -> CursorTypes.CROSSHAIR;
			default -> CursorTypes.POINTING_HAND;
		});
		g.enableScissor(x,y,x+w,y+h);
		int shade=0x92051021;
		if (t>y) g.fill(x,y,x+w,t,shade);
		if (v<y+h) g.fill(x,v,x+w,y+h,shade);
		if (l>x) g.fill(x,t,l,v,shade);
		if (u<x+w) g.fill(u,t,x+w,v,shade);
		if (inside(mx,my) && mode!=Gesture.MOVE) {
			g.fill(mx,y,mx+1,y+h,0x66ffffff);
			g.fill(x,my,x+w,my+1,0x66ffffff);
		}
		g.disableScissor();
		g.enableScissor(x-2,y-2,x+w+2,y+h+2);
		var printing=PrintArea.printing(area);
		if (printing!=null && !printing.equals(r)) {
			int a=edgeX(printing.x()),b=edgeZ(printing.z());
			int cw=Math.max(1,edgeX(printing.x2()+1)-a),ch=Math.max(1,edgeZ(printing.z2()+1)-b);
			g.fill(a,b,a+cw,b+ch,0x36ffbf63);
			frame(g,a,b,cw,ch,0xffffbf63);
		}
		frame(g,l-1,t-1,u-l+2,v-t+2,gesture==Gesture.MOVE?0xffffffff:0xff70f6d2);
		for (int a:new int[]{l,u}) for (int b:new int[]{t,v}) g.fill(a-2,b-2,a+2,b+2,0xffffffff);
		g.disableScissor();
	}
}
