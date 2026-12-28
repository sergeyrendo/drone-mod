package dev.kvn.client;

import net.minecraft.util.RandomSource;

/** Deal every combination once. Shuffle the silhouettes in groups of eight,
 * and independently shuffle the six finishes for each silhouette. */
final class PlumeDeck {
    static final int LAST_FRAME=27; // sky_hit.json: clusters, fire, large smoke, wisps, sand
    record Shape(float spread,float height,float bias,int forks,float width,float spin) {}
    record Finish(int ash,int soil,int stone,float density,float cooling,float drift) {}
    record Card(Shape shape,Finish finish) {}

    private static final Shape[] SHAPES={
        // Broad skirt, column, paired lobes, fan, crown, swirl, low jets, tilted column.
        new Shape(1.29f,.67f,0,0,1.05f,.5f),
        new Shape(.71f,1.43f,0,0,1.16f,.7f),
        new Shape(1.12f,1.08f,0,2,.9f,.8f),
        new Shape(1.18f,.88f,.42f,1,1.04f,.4f),
        new Shape(.98f,1.14f,0,5,.87f,1.1f),
        new Shape(1,1.05f,.14f,3,1.18f,2.3f),
        new Shape(1.23f,.78f,.08f,4,.84f,1.5f),
        new Shape(.93f,1.29f,.35f,0,1.02f,1.3f)
    };
    private static final Finish[] FINISHES={
        new Finish(23,0xb99879,0xa79b8b,1.18f,.95f,.82f),
        new Finish(49,0xe4cfb1,0xc4bfb5,.92f,1.13f,1.04f),
        new Finish(32,0xcdae82,0xb1a79d,1.03f,1.08f,1.2f),
        new Finish(65,0xecd8ad,0xd2cabe,.81f,.9f,1.36f),
        new Finish(38,0xd7bd9b,0xbfb6af,1.08f,1.22f,.91f),
        new Finish(26,0xcca68a,0xaea399,.96f,1.04f,1.14f)
    };
    static final int COUNT=SHAPES.length*FINISHES.length;
    static final PlumeDeck SMOKE=new PlumeDeck(), DUST=new PlumeDeck();
    private final int[] order=new int[COUNT];
    private int next=COUNT, last=-1;

    Card draw(RandomSource random) {
        if (next==COUNT) {
            int stride=SHAPES.length;
            for (int i=0;i<COUNT;i++) order[i]=i;
            for (int shape=0;shape<stride;shape++)
                for (int j=FINISHES.length-1;j>0;j--)
                    swap(shape+j*stride,shape+random.nextInt(j+1)*stride);
            for (int start=0;start<COUNT;start+=stride) {
                for (int j=stride-1;j>0;j--) swap(start+j,start+random.nextInt(j+1));
                int prior=start==0 ? last : order[start-1]%stride;
                if (order[start]%stride==prior) swap(start,start+1+random.nextInt(stride-1));
            }
            next=0;
        }
        int index=order[next++];
        last=index%SHAPES.length;
        return new Card(SHAPES[last],FINISHES[index/SHAPES.length]);
    }

    private void swap(int a,int b) {
        int temp=order[a];
        order[a]=order[b];
        order[b]=temp;
    }
}
