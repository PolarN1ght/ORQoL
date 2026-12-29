package com.orqol.compat.projection;

import java.util.*;

/** Inclusive, north-up coordinates in the placed footprint. The area covers all
 * visible layers. A reservation is not a claim that any blocks have been placed. */
final class CraftArea {
	record Rect(int x,int z,int x2,int z2) {
		static Rect corners(int x,int z,int u,int v) {
			return new Rect(Math.min(x,u),Math.min(z,v),Math.max(x,u),Math.max(z,v));
		}
		int width() {return x2-x+1;}
		int depth() {return z2-z+1;}
		boolean contains(int a,int b) {return a>=x && b>=z && a<=x2 && b<=z2;}
	}
	final int width,depth,originX,originZ;
	final Object key;
	final boolean placed;
	PrintArea.Grid grid;
	final BitSet covered=new BitSet();
	final int[] pixels;
	private final int[] top;
	private final BitSet open=new BitSet();
	final Rect full;
	Rect selection;
	int strideX,strideZ;
	private int phaseX,phaseZ;

	CraftArea(Object key,int width,int depth,int x,int z,boolean placed) {
		this.key=key;
		this.width=width;
		this.depth=depth;
		originX=x;
		originZ=z;
		this.placed=placed;
		if (width<=0 || depth<=0 || (long)width*depth>4_194_304) throw new IllegalArgumentException("Footprint "+width+" x "+depth);
		pixels=new int[width*depth];
		top=new int[pixels.length];
		Arrays.fill(top,-1);
		full=new Rect(0,0,width-1,depth-1);
		select(full);
	}
	void put(int x,int y,int z,int rgb,boolean owed,Map<String,Integer> items) {
		int i=z*width+x;
		if (y>top[i]) {
			pixels[i]=0xff000000|rgb;
			top[i]=y;
		}
		if (owed && !items.isEmpty()) {
			open.set(i);
		}
	}
	boolean needs(int i) {return open.get(i);}
	void select(Rect r) {
		if (!full.contains(r.x,r.z) || !full.contains(r.x2,r.z2) || r.width()<1 || r.depth()<1) throw new IllegalArgumentException("Outside map");
		selection=r;
		strideX=r.width();
		strideZ=r.depth();
		phaseX=r.x%strideX;
		phaseZ=r.z%strideZ;
	}
	void selectTile(int x,int z,int size) {
		select(tile(x,z,size));
		strideX=strideZ=size;
		phaseX=phaseZ=0;
	}
	Rect tile(int x,int z,int size) {
		int u=x/size*size,v=z/size*size;
		return new Rect(u,v,Math.min(width,u+size)-1,Math.min(depth,v+size)-1);
	}
}
