t=np.arange(512)/16000.0
r=np.random.RandomState(11)
INPUTS={"input":(0.4*np.sin(2*np.pi*220*t)+0.1*r.randn(512)).astype(np.float32)[None],
        "sr":np.array([16000],dtype=np.int64),
        "h":(0.1*r.randn(2,1,64)).astype(np.float32),
        "c":(0.1*r.randn(2,1,64)).astype(np.float32)}
